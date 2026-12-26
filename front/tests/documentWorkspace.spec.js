import assert from 'node:assert/strict'
import { test } from 'node:test'
import { launchMockBrowser, mockBrowserUrl } from './browserGuard.cjs'
import { mockAccount } from './account.cjs'
import { createDraft, deleteDocument, saveDocument, toggleSource } from '../src/document/workspace/documents.js'

const sources = [
  { sourceId: 1, sourceType: 'GUIDE', name: '간결하게' },
  { sourceId: 2, sourceType: 'GUIDE', name: '구체적으로' },
  { sourceId: 3, sourceType: 'OTHER_TEXT', name: '활동' },
]

test('new drafts are independent and a second guide cannot be appended', () => {
  assert.notEqual(createDraft().content.pages[0].pageId, createDraft().content.pages[0].pageId)
  assert.deepEqual(createDraft('COVER_LETTER').content.questions, [])
  assert.deepEqual(toggleSource([1, 3], sources[1], sources), [1, 3])
  assert.deepEqual(toggleSource([1, 3], sources[0], sources), [3])
})

test('copy uploads only referenced local images and delete sends revision', async t => {
  const draft = { ...createDraft(), documentId: 12, revision: 4 }
  const assetId = crypto.randomUUID()
  draft.content.pages[0].blocks.push({ type: 'IMAGE', blockId: crypto.randomUUID(), assetId, x: 0, y: 0, width: 10, height: 10 })
  draft.images = { [assetId]: new File(['image'], 'photo.png', { type: 'image/png' }), unused: new Blob() }
  t.mock.method(globalThis, 'fetch', async (path, options) => {
    if (options.method === 'DELETE') {
      assert.equal(path, '/api/documents/12?revision=4')
      return Response.json({ error: null, response: null })
    }
    assert.equal(path, '/api/documents/12/copies')
    assert.equal(options.method, 'POST')
    assert.equal(options.headers['Content-Type'], undefined)
    assert.deepEqual([...options.body.keys()], ['document', assetId])
    const payload = JSON.parse(await options.body.get('document').text())
    assert.equal(payload.revision, 4)
    assert.equal(payload.documentType, undefined)
    return Response.json({ error: null, response: { ...draft, documentId: 13, revision: 0 } })
  })
  assert.equal((await saveDocument(draft, true)).documentId, 13)
  await deleteDocument(draft)
})

const mockBrowserOptions = { skip: !mockBrowserUrl }

test('workspace preserves edits across source dialogs, save, reopen and conflict', mockBrowserOptions, async () => {
  const browser = await launchMockBrowser()
  try {
    const page = await browser.newPage({ viewport: { width: 1440, height: 900 } })
    page.setDefaultTimeout(5000)
    const failures = []
    page.on('pageerror', error => failures.push(error.message))
    let saved
    let conflict = false
    let rejectSource = true
    let copiedGuide
    const chatMessages = []
    let source = { ...sources[2], attachments: [], content: '기록' }
    await page.route(mockBrowserUrl + '/api/**', route => {
      const request = route.request()
      const path = new URL(request.url()).pathname
      const ok = (response, status = 200) => route.fulfill({ status, json: { error: null, response } })
      const list = items => ok({ items, pageNumber: 1, totalPages: 1, totalElements: items.length, pageSize: 20 })
      if (path === '/api/sources' && request.method() === 'POST') {
        assert.deepEqual(request.postDataJSON(), { source_type: 'GUIDE', name: '새 지침', content: '요약' })
        copiedGuide = { sourceId: 4, sourceType: 'GUIDE', name: '새 지침' }
        return ok(copiedGuide, 201)
      }
      if (path === '/api/sources') return list([...sources.slice(0, 2), source, ...(copiedGuide ? [copiedGuide] : [])])
      if (path === '/api/sources/1') {
        if (request.method() === 'PUT') assert.deepEqual(request.postDataJSON(), {
          source_type: 'GUIDE', name: '간결하게', content: '요약', attachment_ids: [],
        })
        return ok({ ...sources[0], content: '요약', attachments: [] })
      }
      if (path === '/api/writing-preferences') return ok({ personal: {} })
      if (path === '/api/documents/42/exports') {
        assert.equal(new URL(request.url()).search, '?revision=0&format=PDF')
        return route.fulfill({ contentType: 'application/pdf', body: '%PDF-1.4' })
      }
      if (path === '/api/sources/3') {
        if (request.method() === 'PUT') {
          if (rejectSource) return route.fulfill({ status: 400, json: { error_message: '저장 실패' } })
          source = { ...source, name: request.postDataJSON().name }
        }
        return ok(source)
      }
      if (path === '/api/templates') return list([{ templateId: 9, documentType: 'RESUME', title: '기본 디자인',
        structure: createDraft().content }])
      if (path === '/api/documents/chat') {
        const { sessionId, requestId, content, message } = request.postDataJSON()
        chatMessages.push(message)
        const [{ pageId, blocks }] = content.pages
        const operation = { type: 'UPDATE_BLOCK', pageId, blockId: blocks[0].blockId, changes: { text: 'AI 변경' } }
        const events = chatMessages.length === 1 ? ['started', 'message_delta', 'question', 'edit_started', 'document_operation', 'completed']
          : ['started', 'edit_started', 'document_operation', 'error']
        const body = events.map(type =>
          'event: ' + type + '\ndata: ' + JSON.stringify({ sessionId, requestId, text: '답변입니다', operation,
            code: 'CHAT_FAILED', question: '어떤 지침을 따를까요?', options: ['이전 대화 유지'], allowFreeInput: true }) + '\n\n').join('')
        return route.fulfill({ contentType: 'text/event-stream', body })
      }
      if (path === '/api/documents' || path === '/api/documents/42') {
        if (request.method() === 'GET') return path.endsWith('/42') ? ok(saved) : list(saved ? [saved] : [])
        if (conflict) return route.fulfill({ status: 409, json: { error: 'DOCUMENT_REVISION_CONFLICT' } })
        const data = request.postDataJSON()
        assert.equal(request.headers()['x-catchup-request'], '1')
        if (saved) assert.equal(data.revision, saved.revision)
        saved = { ...saved, ...data, documentId: 42, revision: saved ? saved.revision + 1 : 0, updatedAt: new Date().toISOString() }
        return ok(saved, request.method() === 'POST' ? 201 : 200)
      }
      return ok(null)
    })
    await mockAccount(page)
    await page.goto(mockBrowserUrl)
    const click = name => page.getByRole('button', { name, exact: true }).click()
    await click('내 문서')
    await click('새 문서 만들기')
    await click('텍스트 추가')
    const text = page.locator('.ProseMirror')
    await text.fill('보존할 본문')
    const title = page.locator('.document-settings input:not([type=checkbox])')
    await title.fill('내 이력')
    const type = page.locator('.document-settings select').first()
    await type.selectOption('COVER_LETTER')
    await click('문항 추가')
    await page.getByLabel('질문', { exact: true }).fill('지원 동기')
    await type.selectOption('RESUME')
    const template = page.locator('.document-settings select').last()
    await template.selectOption('9')
    await page.locator('.document-layout').waitFor()
    page.once('dialog', dialog => dialog.dismiss())
    await click('템플릿 적용')
    assert.equal(await text.innerText(), '보존할 본문')
    await template.selectOption('')
    assert.equal(await title.inputValue(), '내 이력')
    assert.equal(await text.innerText(), '보존할 본문')
    await click('소스 등록')
    await click('등록 취소')
    await page.getByText('소재 ·', { exact: false }).first().click()
    await click('활동 수정')
    await page.locator('dialog #edit-name').fill('수정한 활동')
    await click('수정 저장')
    await page.getByText('저장 실패').waitFor()
    rejectSource = false
    await click('수정 저장')
    await page.getByText('수정한 활동', { exact: true }).waitFor()
    await page.locator('summary').filter({ hasText: '가이드' }).click()
    await page.getByLabel('간결하게', { exact: true }).check()
    assert.equal(await page.getByLabel('구체적으로', { exact: true }).isDisabled(), true)
    await page.getByLabel('간결하게', { exact: true }).uncheck()
    assert.equal(await text.innerText(), '보존할 본문')
    await page.getByLabel('메시지').fill('검토해 주세요')
    await click('보내기')
    await page.getByText('답변입니다').waitFor()
    await page.getByText('AI 변경', { exact: true }).waitFor()
    await click('AI 수정 취소')
    await click('이전 대화 유지')
    await page.getByText('문서 대화 생성 실패').waitFor()
    assert.deepEqual(chatMessages, ['검토해 주세요', '이전 대화 유지'])
    assert.equal(await text.innerText(), '보존할 본문')
    await click('저장')
    await page.getByRole('button', { name: 'PDF', exact: true }).waitFor()
    assert.deepEqual(saved.sourceIds, [])
    assert.equal(saved.templateId, null)
    assert.equal(saved.content.pages[0].blocks[0].text, '보존할 본문')
    const download = page.waitForEvent('download')
    await click('PDF')
    assert.equal((await download).suggestedFilename(), 'document.pdf')
    await page.locator('summary').filter({ hasText: '가이드' }).click()
    await click('간결하게 수정')
    page.once('dialog', dialog => dialog.accept())
    await click('공유 원본 저장')
    await page.getByRole('button', { name: '이 문서에 적용' }).waitFor()
    page.once('dialog', dialog => dialog.dismiss())
    await click('이 문서에 적용')
    assert.equal(await page.getByLabel('간결하게', { exact: true }).isChecked(), false)
    page.once('dialog', dialog => dialog.accept())
    await click('이 문서에 적용')
    assert.equal(await page.getByLabel('간결하게', { exact: true }).isChecked(), true)
    await click('간결하게 수정')
    await page.locator('dialog #edit-name').fill('새 지침')
    page.once('dialog', async dialog => {
      page.once('dialog', next => next.accept())
      await dialog.dismiss()
    })
    await click('새 가이드로 복사')
    await page.getByLabel('새 지침', { exact: true }).waitFor()
    await title.fill('새 제목')
    await click('저장')
    await page.getByText('저장하지 않은 변경').waitFor({ state: 'hidden' })
    assert.deepEqual(saved.sourceIds, [4])
    await click('← 내 문서')
    await page.getByText('새 제목', { exact: true }).click()
    assert.equal(await text.innerText(), '보존할 본문')
    conflict = true
    await title.fill('충돌 제목')
    await click('저장')
    await page.getByText(/다른 곳에서 변경/).waitFor()
    assert.equal(await title.inputValue(), '충돌 제목')
    assert.equal(await text.innerText(), '보존할 본문')
    await page.reload()
    await click('복구')
    assert.equal(await title.inputValue(), '충돌 제목')
    assert.equal(await text.innerText(), '보존할 본문')
    assert.deepEqual(failures, [])
  } finally {
    await browser.close()
  }
})

async function waitForDrafts(page, titles) {
  await page.evaluate(async expected => {
    const db = await new Promise((resolve, reject) => {
      const request = indexedDB.open('catchup-document-drafts')
      request.onsuccess = () => resolve(request.result)
      request.onerror = () => reject(request.error)
    })
    try {
      for (let attempt = 0; attempt < 80; attempt++) {
        const rows = await new Promise((resolve, reject) => {
          const request = db.transaction('drafts').objectStore('drafts').getAll()
          request.onsuccess = () => resolve(request.result)
          request.onerror = () => reject(request.error)
        })
        const actual = rows.map(row => row.title).filter(Boolean).sort()
        if (attempt === 79) throw new Error(JSON.stringify({ actual, expected }))
        if (JSON.stringify(actual) === JSON.stringify(expected.sort())) return
        await new Promise(resolve => setTimeout(resolve, 50))
      }
      throw new Error('Drafts did not reach expected state')
    } finally {
      db.close()
    }
  }, titles)
}

test('two tabs isolate new drafts, merge in-flight saves and clear the previous session', mockBrowserOptions, async () => {
  const browser = await launchMockBrowser()
  try {
    const context = await browser.newContext()
    context.setDefaultTimeout(6000)
    let userId = 1
    const expires = new Date(Date.now() + 3600000).toISOString()
    const imageId = crypto.randomUUID()
    const template = { templateId: 9, documentType: 'RESUME', title: '독립 서식' }
    const copy = createDraft().content
    copy.pages.push(createDraft().content.pages[0])
    const writes = []
    let release
    let saved
    await context.route(mockBrowserUrl + '/api/**', async route => {
      const request = route.request()
      const url = new URL(request.url())
      const ok = response => route.fulfill({ json: { error: null, response } })
      if (url.pathname === '/api/auth/me') return userId
        ? ok({ user_id: userId, email: userId + '@example.test', expires_at: expires })
        : route.fulfill({ status: 401 })
      if (url.pathname === '/api/auth/logout') {
        userId = null
        return ok(null)
      }
      if (url.pathname === '/api/templates/9/copy') {
        assert.equal(url.searchParams.get('documentType'), 'RESUME')
        return ok(copy)
      }
      if (url.pathname.includes('/assets/')) return route.fulfill({ contentType: 'image/png', body: '' })
      if (request.method() === 'GET') {
        if (url.pathname === '/api/documents/42') return ok(saved)
        const items = url.pathname === '/api/templates' ? [template] : []
        return ok({ items, totalPages: 1, pageNumber: 1, pageSize: 20, totalElements: items.length })
      }
      let data
      if (request.method() === 'POST') {
        const form = await new Response(request.postDataBuffer(), { headers: request.headers() }).formData()
        data = JSON.parse(await form.get('document').text())
        const block = data.content.pages[0].blocks[0]
        assert.ok(form.has(block.assetId))
        block.assetId = imageId
      } else data = request.postDataJSON()
      writes.push({ method: request.method(), path: url.pathname, data })
      if (writes.length <= 2) await new Promise(resolve => { release = resolve })
      saved = { ...saved, ...data, documentId: 42, revision: writes.length, updatedAt: new Date().toISOString() }
      return ok(saved)
    })
    const first = await context.newPage()
    const second = await context.newPage()
    const account = await context.newPage()
    const button = (page, name) => page.getByRole('button', { name, exact: true })
    const title = page => page.locator('.document-columns:not([inert]) .document-settings input:not([type=checkbox])')
    for (const page of [first, second, account]) await page.goto(mockBrowserUrl)
    await button(first, '템플릿').click()
    await button(first, '적용').click()
    await first.locator('select[aria-label="페이지"] option').nth(1).waitFor({ state: 'attached' })
    await title(first).fill('첫 탭')
    await button(second, '내 문서').click()
    await button(second, '새 문서 만들기').click()
    await title(second).fill('둘째 탭')
    await waitForDrafts(first, ['첫 탭', '둘째 탭'])
    await second.reload()
    await button(second, '복구').click()
    assert.equal(await title(second).inputValue(), '둘째 탭')
    await button(first, '이미지 추가').click()
    const chooser = first.waitForEvent('filechooser')
    await button(first, '이미지 선택').click()
    await (await chooser).setFiles({ name: 'test.png', mimeType: 'image/png',
      buffer: Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=', 'base64') })
    await first.locator('img[src^="blob:"]').waitFor()
    for (const next of ['등록 중 변경', '수정 중 변경']) {
      const writing = first.waitForRequest(request => ['POST', 'PUT'].includes(request.method()))
      await button(first, '저장').click()
      await writing
      await title(first).fill(next)
      if (next === '등록 중 변경') await button(first, '텍스트 추가').click()
      await first.locator('.ProseMirror').fill(next + ' 본문')
      await waitForDrafts(first, [next, '둘째 탭'])
      release()
      await first.locator('img[src="/api/documents/42/assets/' + imageId + '"]').waitFor()
      await first.locator('.document-workspace > header button.button-primary:enabled').waitFor()
      assert.equal(await title(first).inputValue(), next)
      await waitForDrafts(first, [next, '둘째 탭'])
    }
    await button(first, '저장').click()
    await first.getByText('저장하지 않은 변경').waitFor({ state: 'hidden' })
    assert.deepEqual(writes.map(({ method, path, data }) => [method, path, data.revision, data.title]), [
      ['POST', '/api/documents', undefined, '첫 탭'],
      ['PUT', '/api/documents/42', 1, '등록 중 변경'],
      ['PUT', '/api/documents/42', 2, '수정 중 변경'],
    ])
    assert.equal(writes[1].data.content.pages[0].blocks[0].assetId, imageId)
    assert.equal(writes[1].data.content.pages[0].blocks[1].text, '등록 중 변경 본문')
    assert.equal(writes[2].data.content.pages[0].blocks[1].text, '수정 중 변경 본문')
    await waitForDrafts(first, ['둘째 탭'])
    await title(second).fill('종료 직전')
    await button(account, '로그아웃').click()
    await second.locator('.session-form').waitFor()
    await waitForDrafts(first, [])
    userId = 2
    const changed = () => account.evaluate(() => {
      const channel = new BroadcastChannel('catchup-session')
      channel.postMessage('changed')
      channel.close()
    })
    await changed()
    await first.getByText('2@example.test').waitFor()
    await button(first, '내 문서').click()
    await button(first, '새 문서 만들기').click()
    await title(first).fill('다른 계정')
    await waitForDrafts(first, ['다른 계정'])
    userId = 3
    await changed()
    await first.getByText('3@example.test').waitFor()
    await waitForDrafts(first, [])
  } finally {
    await browser.close()
  }
})

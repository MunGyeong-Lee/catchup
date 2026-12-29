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
    const title = page.getByRole('textbox', { name: '제목', exact: true })
    await title.fill('내 이력')
    const openSetting = async name => {
      await page.locator('.document-setting-dialog').waitFor({ state: 'hidden' })
      await page.locator('.document-settings').getByRole('button', { name }).click()
    }
    await openSetting('문서 유형')
    const type = page.getByRole('combobox', { name: '문서 유형' })
    await type.selectOption('COVER_LETTER')
    await click('완료')
    await click('문항 추가')
    await page.getByLabel('질문', { exact: true }).fill('지원 동기')
    await openSetting('문서 유형')
    await type.selectOption('RESUME')
    await click('완료')
    await openSetting('템플릿')
    const template = page.getByRole('combobox', { name: '템플릿' })
    await template.selectOption('9')
    await page.locator('.document-layout').waitFor()
    page.once('dialog', dialog => dialog.dismiss())
    await click('템플릿 적용')
    assert.equal(await text.innerText(), '보존할 본문')
    await openSetting('템플릿')
    await template.selectOption('')
    await click('완료')
    assert.equal(await title.inputValue(), '내 이력')
    assert.equal(await text.innerText(), '보존할 본문')
    await openSetting('소스')
    await click('소스 등록')
    await click('등록 취소')
    await click('활동 수정')
    await page.locator('dialog #edit-name').fill('수정한 활동')
    await click('수정 저장')
    await page.getByText('저장 실패').waitFor()
    rejectSource = false
    await click('수정 저장')
    await openSetting('소스')
    await page.getByText('수정한 활동', { exact: true }).waitFor()
    await click('완료')
    await openSetting('가이드')
    await page.getByLabel('간결하게', { exact: true }).check()
    assert.equal(await page.getByLabel('구체적으로', { exact: true }).isDisabled(), true)
    await page.getByLabel('간결하게', { exact: true }).uncheck()
    await click('완료')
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
    const successToast = page.locator('.toast-bar[data-kind="success"]').filter({ hasText: /^저장했어요\.$/ })
    const editorLayout = () => page.locator('.document-actions, .document-editor')
      .evaluateAll(elements => elements.map(element => element.getBoundingClientRect().toJSON()))
    if (await successToast.count()) await successToast.getByRole('button').click()
    const initialLayout = await editorLayout()
    assert.equal(initialLayout.length, 2)
    await click('저장')
    await successToast.waitFor()
    assert.deepEqual(await editorLayout(), initialLayout)
    await successToast.getByRole('button').click()
    await click('다운로드')
    await page.getByRole('button', { name: 'PDF', exact: true }).waitFor()
    assert.deepEqual(saved.sourceIds, [])
    assert.equal(saved.templateId, null)
    assert.equal(saved.content.pages[0].blocks[0].text, '보존할 본문')
    const download = page.waitForEvent('download')
    await click('PDF')
    assert.equal((await download).suggestedFilename(), 'document.pdf')
    await openSetting('가이드')
    await click('간결하게 수정')
    page.once('dialog', dialog => dialog.accept())
    await click('공유 원본 저장')
    await page.getByRole('button', { name: '이 문서에 적용' }).waitFor()
    page.once('dialog', dialog => dialog.dismiss())
    await click('이 문서에 적용')
    await openSetting('가이드')
    assert.equal(await page.getByLabel('간결하게', { exact: true }).isChecked(), false)
    await click('완료')
    page.once('dialog', dialog => dialog.accept())
    await click('이 문서에 적용')
    await openSetting('가이드')
    assert.equal(await page.getByLabel('간결하게', { exact: true }).isChecked(), true)
    await click('간결하게 수정')
    await page.locator('dialog #edit-name').fill('새 지침')
    page.once('dialog', async dialog => {
      page.once('dialog', next => next.accept())
      await dialog.dismiss()
    })
    await click('새 가이드로 복사')
    await openSetting('가이드')
    await page.getByLabel('새 지침', { exact: true }).waitFor()
    await click('완료')
    await title.fill('새 제목')
    await click('저장')
    await page.getByText('저장하지 않은 변경').waitFor({ state: 'hidden' })
    await successToast.waitFor()
    assert.deepEqual(saved.sourceIds, [4])
    await title.fill('반복 저장')
    await click('저장')
    await page.getByText('저장하지 않은 변경').waitFor({ state: 'hidden' })
    assert.equal(saved.title, '반복 저장')
    assert.equal(await successToast.count(), 1)
    await successToast.waitFor({ state: 'detached', timeout: 8000 })
    await click('← 내 문서')
    await page.getByText('반복 저장', { exact: true }).click()
    assert.equal(await text.innerText(), '보존할 본문')
    conflict = true
    await title.fill('충돌 제목')
    await click('저장')
    await page.getByText(/다른 곳에서 변경/).waitFor()
    assert.equal(await successToast.count(), 0)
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
    const title = page => page.locator('.document-actions input[aria-label=제목]:enabled')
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
      await first.getByText('저장 요청 후 편집한 내용은 남겨 두었어요.', { exact: true }).waitFor()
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

test('GUIDE options load independently and never import personal preferences', mockBrowserOptions, async t => {
  const browser = await launchMockBrowser()
  t.after(() => browser.close())
  for (const failed of [null, 'REFERENCE', 'TARGET_COMPANY']) {
    const page = await browser.newPage()
    page.setDefaultTimeout(5000)
    const unexpected = []
    const guide = { sourceId: 7, sourceType: 'GUIDE', name: '지침', content: '본문', attachments: [] }
    await page.route(mockBrowserUrl + '/api/**', route => {
      const request = route.request()
      const { pathname, searchParams } = new URL(request.url())
      const ok = (response, status = 200) => route.fulfill({ status, json: { error: null, response } })
      if (pathname === '/api/sources/7') return ok(guide)
      if (pathname !== '/api/sources') {
        unexpected.push(pathname)
        return route.abort()
      }
      if (request.method() === 'POST') {
        assert.deepEqual(request.postDataJSON(), { source_type: 'GUIDE', name: '지침', content: '본문' })
        return ok(guide, 201)
      }
      const type = searchParams.get('sourceType')
      if (type && type === failed) return route.fulfill({ status: 500, json: {} })
      const reference = type === 'REFERENCE'
      const items = type ? [{ sourceId: reference ? 8 : 9, sourceType: type, name: reference ? '샘플' : '지원처' }] : []
      return ok({ items, pageNumber: 1, totalPages: 1, totalElements: items.length, pageSize: 9 })
    })
    await mockAccount(page)
    await page.addInitScript(() => {
      window.addEventListener('catchup:guide-saved', event => { window.savedGuide = event.detail })
    })
    await page.goto(mockBrowserUrl)
    const register = page.getByRole('button', { name: '소스 등록', exact: true })
    await register.click()
    await page.locator('#source-type').click()
    await page.getByRole('option', { name: '작성 가이드' }).click()
    await page.locator('#name').fill('지침')
    await page.locator('#content').fill('본문')
    if (failed) await page.getByText(/불러오지 못했어요/).waitFor()
    if (failed !== 'REFERENCE') await page.getByLabel('샘플').check()
    if (failed !== 'TARGET_COMPANY') await page.getByLabel('지원회사').selectOption('9')
    assert.equal(await page.getByRole('button', { name: /개인 작성 설정/ }).count(), 0)
    page.once('dialog', dialog => dialog.dismiss())
    await register.click()
    await page.waitForFunction(() => Boolean(window.savedGuide))
    assert.deepEqual(await page.evaluate(() => window.savedGuide), {
      sourceId: 7, referenceIds: failed === 'REFERENCE' ? [] : [8], companyId: failed === 'TARGET_COMPANY' ? null : 9,
    })
    assert.deepEqual(unexpected, [])
    await page.close()
  }
})

test('retired screens return to sources and AI limits remain visible after refresh', mockBrowserOptions, async t => {
  const browser = await launchMockBrowser()
  t.after(() => browser.close())
  const page = await browser.newPage()
  page.setDefaultTimeout(5000)
  const unexpected = []
  let limited = true
  await page.route(mockBrowserUrl + '/api/**', route => {
    const path = new URL(route.request().url()).pathname
    const ok = response => route.fulfill({ json: { error: null, response } })
    if (path === '/api/sources') return ok({ items: [], pageNumber: 1, totalPages: 0 })
    if (path === '/api/ai/connection') return ok({
      connectionStatus: 'READY', operationStatus: 'IDLE', generationAvailable: !limited, usageLimitReached: limited,
    })
    unexpected.push(path)
    return route.abort()
  })
  await mockAccount(page)
  await page.addInitScript(() => {
    history.replaceState({ catchup: { userId: 1, index: 2, tab: 'jobs', screen: 'list', pages: {} } }, '')
  })
  await page.goto(mockBrowserUrl)
  const button = name => page.getByRole('button', { name, exact: true })
  await button('소스 등록').waitFor()
  assert.equal(await button('AI 생성 작업').count(), 0)
  await button('AI 설정').click()
  const warning = page.getByText(/최근 AI 요청에서 ChatGPT 사용 한도/)
  await warning.waitFor()
  await button('상태 새로고침').click()
  await page.getByText('연결 상태를 새로고침했어요.').waitFor()
  assert.ok(await warning.isVisible())
  assert.ok(await button('연결 해제').isEnabled())
  limited = false
  await button('상태 새로고침').click()
  await warning.waitFor({ state: 'hidden' })
  assert.deepEqual(unexpected, [])
})

test('document list retries, restores page two and keeps the original after copy deletion', mockBrowserOptions, async t => {
  const browser = await launchMockBrowser()
  t.after(() => browser.close())
  const page = await browser.newPage()
  page.setDefaultTimeout(5000)
  const original = { ...createDraft(), documentId: 21, title: '원본', revision: 2, updatedAt: new Date().toISOString() }
  let copy
  let failList = true
  let conflict = true
  await page.route(mockBrowserUrl + '/api/**', route => {
    const request = route.request()
    const { pathname, searchParams } = new URL(request.url())
    const ok = (response, status = 200) => route.fulfill({ status, json: { error: null, response } })
    if (pathname === '/api/documents') {
      if (failList) return route.fulfill({ status: 503, json: {} })
      const pageNumber = Number(searchParams.get('page_number'))
      return ok({ pageNumber, totalPages: 2, items: pageNumber === 2 ? [original] : [{ ...original, documentId: 1, title: '첫 문서' }] })
    }
    if (pathname === '/api/documents/21') return ok(original)
    if (pathname === '/api/documents/21/copies') {
      assert.equal(request.method(), 'POST')
      assert.equal(request.postDataJSON().revision, 2)
      copy = { ...original, ...request.postDataJSON(), documentId: 22, revision: 0 }
      return ok(copy, 201)
    }
    if (pathname === '/api/documents/22') {
      if (request.method() === 'GET') return ok(copy)
      assert.equal(request.method(), 'DELETE')
      assert.equal(searchParams.get('revision'), '0')
      if (conflict) return route.fulfill({ status: 409, json: {} })
      copy = null
      return ok(null)
    }
    return ok({ items: [], pageNumber: 1, totalPages: 0 })
  })
  await mockAccount(page)
  await page.goto(mockBrowserUrl)
  const click = name => page.getByRole('button', { name, exact: true }).click()
  await click('내 문서')
  await page.getByRole('alert').getByText('다시 시도').waitFor()
  failList = false
  await click('다시 시도')
  await click('2 페이지')
  await page.getByText('원본', { exact: true }).click()
  page.once('dialog', dialog => dialog.accept('복사본'))
  await click('문서 관리')
  await click('다른 이름으로 저장')
  await page.locator('.document-actions input[value="복사본"]').waitFor()
  page.on('dialog', dialog => dialog.accept())
  if (!await page.locator('#document-management').isVisible()) await click('문서 관리')
  await click('삭제')
  await page.getByText('다른 곳에서 변경된 문서예요. 다시 열어 주세요.').waitFor()
  conflict = false
  if (!await page.locator('#document-management').isVisible()) await click('문서 관리')
  await click('삭제')
  await page.getByText('원본', { exact: true }).waitFor()
  assert.equal(copy, null)
  assert.equal(await page.getByRole('button', { name: '2 페이지' }).getAttribute('aria-current'), 'page')
})

test('chat distinguishes quota, connection and transient failures and retries only on request', mockBrowserOptions, async t => {
  const browser = await launchMockBrowser()
  t.after(() => browser.close())
  const page = await browser.newPage()
  page.setDefaultTimeout(5000)
  const attempts = []
  await page.route(mockBrowserUrl + '/api/**', route => {
    const path = new URL(route.request().url()).pathname
    const ok = response => route.fulfill({ json: { error: null, response } })
    if (path === '/api/ai/connection') return ok({
      connectionStatus: 'NOT_REGISTERED', operationStatus: 'IDLE', generationAvailable: false,
    })
    if (path !== '/api/documents/chat') return ok({ items: [], pageNumber: 1, totalPages: 0 })
    const request = route.request().postDataJSON()
    attempts.push(request)
    const { sessionId, requestId } = request
    if (attempts.length === 2) return route.fulfill({ status: 403, json: { error: 'AI_GENERATION_PLAN_ACCESS_REQUIRED' } })
    const frame = (type, data = {}) => 'event: ' + type + '\ndata: ' + JSON.stringify({ sessionId, requestId, ...data }) + '\n\n'
    const code = ['AI_GENERATION_USAGE_LIMIT', null, 'AI_CONNECTION_NOT_REGISTERED', 'AI_GENERATION_UNAVAILABLE'][attempts.length - 1]
    const body = frame('started') + (code ? frame('error', { code }) : frame('message_delta', { text: '재시도 성공' }) + frame('completed'))
    return route.fulfill({ contentType: 'text/event-stream', body })
  })
  await mockAccount(page)
  await page.goto(mockBrowserUrl)
  const button = name => page.getByRole('button', { name, exact: true })
  const click = name => button(name).click()
  await click('내 문서')
  await click('새 문서 만들기')
  await click('텍스트 추가')
  const text = page.locator('.ProseMirror')
  await text.fill('저장 전 내용')
  const input = page.getByLabel('메시지')
  await input.fill('문장 검토')
  await click('보내기')
  const alert = page.locator('.document-chat [role=alert]')
  await alert.filter({ hasText: '사용 한도' }).waitFor()
  await input.fill('다음 메시지')
  await click('AI 설정으로 이동')
  await page.getByRole('dialog', { name: 'AI 설정' }).getByText('연결된 ChatGPT 계정이 없어요.').waitFor()
  await click('문서로 돌아가기')
  assert.equal(attempts.length, 1)
  assert.equal(await text.innerText(), '저장 전 내용')
  await click('대화 다시 시도')
  await alert.filter({ hasText: '플랜 사용 권한' }).waitFor()
  await click('대화 다시 시도')
  await alert.filter({ hasText: '계정을 연결' }).waitFor()
  await click('대화 다시 시도')
  await alert.filter({ hasText: '잠시 후' }).waitFor()
  assert.equal(await button('AI 설정으로 이동').count(), 0)
  assert.doesNotMatch(await alert.innerText(), /한도/)
  await click('대화 다시 시도')
  await page.getByText('재시도 성공').waitFor()
  assert.equal(await alert.count(), 0)
  assert.equal(await button('대화 다시 시도').count(), 0)
  assert.equal(await input.inputValue(), '다음 메시지')
  assert.equal(await page.locator('.document-chat .user-message').count(), 1)
  assert.equal(new Set(attempts.map(item => item.requestId)).size, 5)
  assert.equal(new Set(attempts.map(item => item.sessionId)).size, 1)
  assert.ok(attempts.every(item => item.message === '문장 검토' && item.history.length === 0))
})

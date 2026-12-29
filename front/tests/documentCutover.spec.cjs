const { test } = require('node:test')
const assert = require('node:assert/strict')
const { browserUrl, requireDisposableApp } = require('./browserGuard.cjs')
const { captureChatEvents, readChatEvents } = require('./browserEvents.cjs')
const { randomUUID } = require('node:crypto')
const { loginFixture, testApi } = require('./account.cjs')

test('document workspace uses isolated Spring storage, chat and revision checks', { skip: !browserUrl }, async t => {
  const browser = await requireDisposableApp()
  t.after(() => browser.close())
  for (const [documentType, label] of Object.entries({
    RESUME: '이력서', CAREER_DESCRIPTION: '경력기술서', PORTFOLIO: '포트폴리오',
  })) {
    await t.test(label, async scenario => {
      const page = await browser.newPage({ viewport: { width: 1500, height: 960 } })
      scenario.after(() => page.context().close())
      await checkLayoutDocument(scenario, page, documentType, label)
    })
  }
})

async function checkLayoutDocument(t, page, documentType, label) {
  const originalTitle = '통합 ' + label
  const updatedTitle = '수정된 ' + label
  const copyTitle = label + ' 분리 사본'
  page.setDefaultTimeout(10000)
  const errors = []
  page.on('pageerror', error => errors.push(error.message))
  const api = testApi(page)
  const click = name => page.getByRole('button', { name, exact: true }).click()
  const action = async (button, method, path, status) => {
    const pending = page.waitForResponse(r => new URL(r.url()).pathname === path && r.request().method() === method)
    await click(button)
    const result = await pending
    assert.equal(result.status(), status, path)
    return result
  }
  await loginFixture(page)
  const guide = await api.post('/api/sources', { data: { source_type: 'GUIDE', name: '검토 지침', content: '간결하게 작성' } })
  assert.equal(guide.status(), 201)
  const guideId = (await guide.json()).response.sourceId
  await page.goto(browserUrl)
  await click('내 문서')
  await click('새 문서 만들기')
  const title = page.getByRole('textbox', { name: '제목', exact: true })
  await page.getByRole('button', { name: /^문서 유형/ }).click()
  await page.getByRole('combobox', { name: '문서 유형' }).selectOption(documentType)
  await click('완료')
  await title.fill(originalTitle)
  await page.getByRole('button', { name: /^가이드/ }).click()
  await page.getByLabel('검토 지침', { exact: true }).check()
  await click('완료')
  await click('텍스트 추가')
  const text = page.locator('.de-stage .ProseMirror')
  await text.fill('승인 전 본문')
  const chat = async (message, button = '보내기') => {
    if (button === '보내기') await page.getByLabel('메시지').fill(message)
    await captureChatEvents(page)
    const response = await action(button, 'POST', '/api/documents/chat', 200)
    const request = response.request().postDataJSON()
    assert.equal(request.documentType, documentType)
    assert.equal(request.message, message)
    assert.deepEqual(request.context.sourceIds, [guideId])
    assert.equal(request.selection.blockId, request.content.pages[0].blocks[0].blockId)
    const events = await readChatEvents(page, response)
    if (message !== '지침 검토') {
      assert.deepEqual(events[2].data.operation, {
        type: 'UPDATE_BLOCK', pageId: request.selection.pageId, blockId: request.selection.blockId,
        changes: { text: message === '복원 검증' ? '미확정 본문' : '승인된 본문' },
      })
    }
    if (message === '복원 검증') assert.equal(events[3].data.code, 'AI_GENERATION_UNAVAILABLE')
    return events.map(event => event.type)
  }
  assert.deepEqual(await chat('지침 검토'), ['started', 'question', 'completed'])
  await page.getByText(/작성 지침 충돌/).waitFor()
  assert.equal(await text.innerText(), '승인 전 본문')
  assert.deepEqual(await chat('가이드 적용', '가이드 적용'), ['started', 'edit_started', 'document_operation', 'completed'])
  await page.getByText('승인된 본문', { exact: true }).waitFor()
  assert.deepEqual(await chat('복원 검증'), ['started', 'edit_started', 'document_operation', 'error'])
  const chatPanel = page.locator('.document-chat')
  const alert = chatPanel.getByRole('alert')
  await alert.waitFor()
  assert.equal(await alert.innerText(), 'ChatGPT 응답을 받지 못했어요. 잠시 후 다시 시도해 주세요.')
  await chatPanel.getByRole('button', { name: '대화 다시 시도', exact: true }).waitFor()
  assert.equal(await chatPanel.getByRole('button', { name: 'AI 설정으로 이동', exact: true }).count(), 0)
  assert.equal(await text.innerText(), '승인된 본문')
  t.diagnostic('GUIDE approval and error rollback verified')
  await click('이미지 추가')
  const chooser = page.waitForEvent('filechooser')
  await click('이미지 선택')
  await (await chooser).setFiles({ name: 'sample.png', mimeType: 'image/png',
    buffer: Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=', 'base64') })
  await page.locator('img[src^="blob:"]').waitFor()
  const saved = (await (await action('저장', 'POST', '/api/documents', 201)).json()).response
  assert.equal(saved.documentType, documentType)
  assert.deepEqual(saved.sourceIds, [guideId])
  assert.equal(saved.content.pages[0].blocks[0].text, '승인된 본문')
  const path = '/api/documents/' + saved.documentId
  const imageId = saved.content.pages[0].blocks.find(block => block.type === 'IMAGE').assetId
  assert.equal((await api.get(path + '/assets/' + imageId)).status(), 200)
  await click('← 내 문서')
  await page.getByRole('list', { name: '내 문서 목록' }).getByRole('button', { name: originalTitle, exact: true }).click()
  await text.waitFor()
  assert.equal(await text.innerText(), '승인된 본문')
  await title.fill(updatedTitle)
  const updated = (await (await action('저장', 'PUT', path, 200)).json()).response
  assert.equal(updated.revision, saved.revision + 1)
  await click('문서 관리')
  page.once('dialog', dialog => dialog.accept(copyTitle))
  const copy = (await (await action('다른 이름으로 저장', 'POST', path + '/copies', 201)).json()).response
  assert.notEqual(copy.documentId, saved.documentId)
  assert.equal(copy.documentType, documentType)
  assert.equal(copy.content.pages[0].blocks[0].text, '승인된 본문')
  const copyImage = copy.content.pages[0].blocks.find(block => block.type === 'IMAGE').assetId
  assert.notEqual(copyImage, imageId)
  const copyPath = '/api/documents/' + copy.documentId
  assert.equal((await api.get(copyPath + '/assets/' + copyImage)).status(), 200)
  await page.waitForFunction(expected => document.querySelector('input[aria-label="제목"]')?.value === expected, copyTitle)
  await text.fill('사본 전용 본문')
  const editedCopy = (await (await action('저장', 'PUT', copyPath, 200)).json()).response
  assert.equal(editedCopy.content.pages[0].blocks[0].text, '사본 전용 본문')
  await click('← 내 문서')
  await page.getByRole('list', { name: '내 문서 목록' }).getByRole('button', { name: updatedTitle, exact: true }).click()
  await text.waitFor()
  assert.equal(await text.innerText(), '승인된 본문')
  const original = (await (await api.get(path)).json()).response
  assert.equal(original.title, updatedTitle)
  assert.equal(original.revision, updated.revision)
  assert.deepEqual(original.content, updated.content)
  assert.deepEqual(original.sourceIds, updated.sourceIds)
  for (const format of ['PDF', 'PNG']) {
    if (!await page.locator('#document-formats').isVisible()) await click('다운로드')
    const download = page.waitForEvent('download')
    const result = await action(format, 'GET', path + '/exports', 200)
    const query = new URL(result.url()).searchParams
    assert.equal(query.get('revision'), String(updated.revision))
    assert.equal(query.get('format'), format)
    assert.equal((await result.body()).subarray(0, 4).toString('hex'), format === 'PDF' ? '25504446' : '89504e47')
    assert.ok((await download).suggestedFilename().endsWith('.' + format.toLowerCase()))
  }
  await click('← 내 문서')
  await page.getByRole('list', { name: '내 문서 목록' }).getByRole('button', { name: copyTitle, exact: true }).click()
  await text.waitFor()
  assert.equal(await text.innerText(), '사본 전용 본문')
  t.diagnostic(label + ' multipart create, independent copy, reopen, PDF and PNG verified')
  const { revision, content, sourceIds, templateId } = editedCopy
  const newer = await api.put(copyPath, { data: { revision, content, sourceIds, templateId, title: '다른 세션' } })
  assert.equal(newer.status(), 200)
  await title.fill('로컬 변경')
  await action('저장', 'PUT', copyPath, 409)
  await page.getByText(/다른 곳에서 변경/).waitFor()
  assert.equal(await title.inputValue(), '로컬 변경')
  assert.equal((await (await api.get(copyPath)).json()).response.title, '다른 세션')
  assert.equal((await (await api.get(path)).json()).response.title, updatedTitle)
  await click('← 내 문서')
  await click('나가기')
  await action('로그아웃', 'POST', '/api/auth/logout', 200)
  await page.getByRole('button', { name: '로그인', exact: true }).waitFor()
  assert.equal((await api.get(path)).status(), 401)
  assert.equal((await api.post('/api/documents/chat', { data: {
    sessionId: randomUUID(), requestId: randomUUID(), message: '인증 확인', documentType,
    content: { schemaVersion: 1, pages: [] }, context: {}, history: [],
  } })).status(), 401)
  assert.deepEqual(errors, [])
}

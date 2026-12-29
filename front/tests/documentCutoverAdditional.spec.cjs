const assert = require('node:assert/strict')
const { randomUUID } = require('node:crypto')
const { test } = require('node:test')
const { browserUrl, requireDisposableApp } = require('./browserGuard.cjs')
const { installChatStream, captureChatEvents, readChatEvents } = require('./browserEvents.cjs')
const { loginFixture, testApi, testCredentials } = require('./account.cjs')

async function selectCoverLetter(page) {
  await page.getByRole('button', { name: /^문서 유형/ }).click()
  const dialog = page.getByRole('dialog', { name: '문서 유형' })
  await dialog.getByRole('combobox', { name: '문서 유형' }).selectOption('COVER_LETTER')
  await dialog.getByRole('button', { name: '완료' }).click()
}

async function workspace(browser, prepareLogin = false) {
  const page = await browser.newPage({ viewport: { width: 1500, height: 950 } })
  page.setDefaultTimeout(9000)
  const loginTab = prepareLogin ? await page.context().newPage() : null
  if (loginTab) {
    await loginTab.goto(browserUrl)
    await loginTab.getByRole('button', { name: '로그인', exact: true }).waitFor()
  }
  await loginFixture(page)
  const api = testApi(page)
  const click = name => page.getByRole('button', { name, exact: true }).click()
  const title = page.getByRole('textbox', { name: '제목', exact: true })
  async function write(button, method, path, status) {
    const pending = page.waitForResponse(r => r.request().method() === method && new URL(r.url()).pathname === path)
    await click(button)
    const response = await pending
    assert.equal(response.status(), status, path)
    return (await response.json()).response
  }
  return { page, api, click, title, write, loginTab }
}

test('additional isolated cutover checks', { skip: !browserUrl }, async t => {
  const browser = await requireDisposableApp()
  t.after(() => browser.close())
  await t.test('reuse template twice, delete source and independently edit both documents', async () => {
    const { page, api, click, title, write } = await workspace(browser)
    await page.goto(browserUrl)
    await click('템플릿')
    await click('새 템플릿')
    await page.getByLabel('템플릿 이름').fill('반복 서식')
    await click('텍스트 추가')
    const text = page.locator('.de-stage .ProseMirror')
    await text.fill('저장하지 않을 문구')
    const template = await write('저장', 'POST', '/api/templates', 201)
    await click('목록')
    const documents = []
    for (const name of ['첫 문서', '둘째 문서']) {
      await click('적용')
      await text.waitFor()
      assert.equal((await text.innerText()).trim(), '')
      await title.fill(name)
      await text.fill(name + ' 내용')
      const document = await write('저장', 'POST', '/api/documents', 201)
      assert.equal(document.templateId, template.templateId)
      documents.push(document)
      await click('← 내 문서')
      await click('템플릿')
    }
    const pages = [template.structure, ...documents.map(item => item.content)].map(item => item.pages[0])
    assert.equal(new Set(pages.map(item => item.pageId)).size, 3)
    assert.equal(new Set(pages.map(item => item.blocks[0].blockId)).size, 3)
    page.once('dialog', dialog => dialog.accept())
    await write('삭제', 'DELETE', '/api/templates/' + template.templateId, 200)
    await click('내 문서')
    for (const document of documents) {
      await page.getByText(document.title, { exact: true }).click()
      await text.waitFor()
      assert.equal(await text.innerText(), document.title + ' 내용')
      await text.fill(document.title + ' 독립 수정')
      const result = await write('저장', 'PUT', '/api/documents/' + document.documentId, 200)
      assert.equal(result.templateId ?? null, null)
      await click('← 내 문서')
    }
    for (const document of documents) {
      const result = (await (await api.get('/api/documents/' + document.documentId)).json()).response
      assert.equal(result.content.pages[0].blocks[0].text, document.title + ' 독립 수정')
    }
    await page.close()
  })

  await t.test('cover letter AI success, rollback, clipboard, independent copy, reopen and PDF', async () => {
    const { page, click, title, write, api } = await workspace(browser)
    await page.addInitScript(() => {
      Object.defineProperty(navigator, 'clipboard', { value: { writeText: async value => { window.testAnswer = value } } })
    })
    await page.goto(browserUrl)
    await click('내 문서')
    await click('새 문서 만들기')
    await selectCoverLetter(page)
    await title.fill('빈 자기소개서')
    const empty = await write('저장', 'POST', '/api/documents', 201)
    assert.deepEqual(empty.content.questions, [])
    await click('문항 추가')
    await page.getByLabel('질문', { exact: true }).fill('지원 동기')
    const answer = page.locator('.question-editor textarea').nth(1)
    await answer.fill('초안')
    const path = '/api/documents/' + empty.documentId
    const draft = await write('저장', 'PUT', path, 200)
    async function sendAnswer(message, terminal) {
      await answer.focus()
      await page.getByLabel('메시지').fill(message)
      await captureChatEvents(page)
      const pending = page.waitForResponse(response => response.request().method() === 'POST'
        && response.url() === browserUrl + '/api/documents/chat')
      await click('보내기')
      const response = await pending
      assert.equal(response.status(), 200)
      const request = response.request().postDataJSON()
      assert.equal(request.documentType, 'COVER_LETTER')
      assert.equal(request.selection.questionId, draft.content.questions[0].questionId)
      assert.equal(request.message, message)
      const events = await readChatEvents(page, response)
      assert.deepEqual(events.map(event => event.type), ['started', 'edit_started', 'document_operation', terminal])
      assert.deepEqual(events[2].data.operation, {
        type: 'UPDATE_ANSWER', questionId: request.selection.questionId,
        answer: terminal === 'error' ? '미확정 답변' : '검증한 답변',
      })
      if (terminal === 'error') assert.equal(events[3].data.code, 'AI_GENERATION_UNAVAILABLE')
    }
    await sendAnswer('답변 작성', 'completed')
    await page.getByRole('button', { name: 'AI 수정 취소' }).waitFor()
    assert.equal(await answer.inputValue(), '검증한 답변')
    await sendAnswer('복원 검증', 'error')
    const alert = page.locator('.document-chat').getByRole('alert')
    await alert.waitFor()
    assert.equal(await alert.innerText(), 'ChatGPT 응답을 받지 못했어요. 잠시 후 다시 시도해 주세요.')
    assert.equal(await answer.inputValue(), '검증한 답변')
    await click('답변 복사')
    await page.getByText('복사했습니다.').waitFor()
    assert.equal(await page.evaluate(() => window.testAnswer), '검증한 답변')
    const saved = await write('저장', 'PUT', path, 200)
    assert.equal(saved.content.questions[0].questionId, draft.content.questions[0].questionId)
    assert.equal(saved.content.questions[0].answer, '검증한 답변')
    await click('문서 관리')
    page.once('dialog', dialog => dialog.accept('답변 사본'))
    const copy = await write('다른 이름으로 저장', 'POST', path + '/copies', 201)
    assert.notEqual(copy.documentId, saved.documentId)
    await page.waitForFunction(() => document.querySelector('input[aria-label="제목"]')?.value === '답변 사본')
    await answer.fill('사본만 수정')
    const editedCopy = await write('저장', 'PUT', '/api/documents/' + copy.documentId, 200)
    assert.equal(editedCopy.content.questions[0].answer, '사본만 수정')
    const original = (await (await api.get(path)).json()).response
    assert.equal(original.title, saved.title)
    assert.equal(original.revision, saved.revision)
    assert.deepEqual(original.content, saved.content)
    for (const document of [editedCopy, saved]) {
      await click('← 내 문서')
      await page.getByRole('list', { name: '내 문서 목록' }).getByRole('button', { name: document.title, exact: true }).click()
      await answer.waitFor()
      assert.equal(await answer.inputValue(), document.content.questions[0].answer)
    }
    await click('다운로드')
    const download = page.waitForEvent('download')
    const pdf = page.waitForResponse(response => response.request().method() === 'GET'
      && new URL(response.url()).pathname === path + '/exports')
    await click('PDF')
    const response = await pdf
    assert.equal(response.status(), 200)
    const query = new URL(response.url()).searchParams
    assert.equal(query.get('revision'), String(saved.revision))
    assert.equal(query.get('format'), 'PDF')
    assert.equal((await response.body()).subarray(0, 4).toString(), '%PDF')
    assert.ok((await download).suggestedFilename().endsWith('.pdf'))
    await page.close()
  })

  await t.test('declining GUIDE edits preserves the source and both linked documents', async () => {
    const { page, api, click, title, write } = await workspace(browser)
    const guide = await api.post('/api/sources', { data: {
      source_type: 'GUIDE', name: '검토 지침', content: '간결하게 작성',
    } })
    assert.equal(guide.status(), 201)
    const guideId = (await guide.json()).response.sourceId
    await page.goto(browserUrl)
    await click('내 문서')
    await click('새 문서 만들기')
    await title.fill('거절 원본')
    await page.getByRole('button', { name: /^가이드/ }).click()
    await page.getByLabel('검토 지침', { exact: true }).check()
    await click('완료')
    await click('텍스트 추가')
    const text = page.locator('.de-stage .ProseMirror')
    await text.fill('거절 전 본문')
    const saved = await write('저장', 'POST', '/api/documents', 201)
    const path = '/api/documents/' + saved.documentId
    const copy = await api.post(path + '/copies', { data: { title: '별도 문서', revision: saved.revision,
      content: saved.content, sourceIds: saved.sourceIds, templateId: saved.templateId } })
    assert.equal(copy.status(), 201)
    const other = (await copy.json()).response
    assert.deepEqual(other.sourceIds, [guideId])
    const snapshot = () => Promise.all(['/api/sources/' + guideId, path, '/api/documents/' + other.documentId]
      .map(async url => {
        const result = await api.get(url)
        assert.equal(result.status(), 200)
        return (await result.json()).response
      }))
    const baseline = await snapshot()
    await text.click()
    await page.getByLabel('메시지').fill('지침 검토')
    await click('보내기')
    await page.getByText(/작성 지침 충돌/).waitFor()
    await click('대화 유지')
    await page.getByText('기존 대화와 본문을 유지했습니다.').waitFor()
    assert.equal(await text.innerText(), '거절 전 본문')
    assert.deepEqual(await snapshot(), baseline)
    await page.close()
  })

  await t.test('real chat POST 401 expires the editor and clears its draft', async () => {
    // Keep the browser's original fetch. No stream binding or synthetic Response here.
    const { page, click, title, api } = await workspace(browser)
    await page.goto(browserUrl)
    await click('내 문서')
    await click('새 문서 만들기')
    await title.fill('만료 전 비공개 문서')
    await page.getByLabel('메시지').fill('만료 전 비공개 메시지')
    const hasDraft = async () => (await drafts(page)).some(row => row.title === '만료 전 비공개 문서')
    await t.waitFor(async () => assert.ok(await hasDraft()), { timeout: 6000 })
    // Invalidate the session outside the UI so the editor learns of expiry from chat.
    assert.equal((await api.post('/api/auth/logout')).status(), 200)
    const denied = page.waitForResponse(response => response.request().method() === 'POST'
      && response.url() === browserUrl + '/api/documents/chat')
    await click('보내기')
    const response = await denied
    assert.equal(response.status(), 401)
    assert.equal(response.request().headers()['x-catchup-request'], '1')
    assert.equal(response.request().postDataJSON().message, '만료 전 비공개 메시지')
    await page.getByText(/로그인 시간이 만료됐어요/).waitFor()
    await page.getByRole('button', { name: '로그인', exact: true }).waitFor()
    assert.equal(await page.locator('.document-workspace').count(), 0)
    assert.equal(await page.getByLabel('메시지').count(), 0)
    await t.waitFor(async () => assert.equal(await hasDraft(), false), { timeout: 6000 })
    await page.context().close()
  })

  await t.test('real 409 leaves an IndexedDB draft that can be recovered after reload', async () => {
    const { page, click, title, write, api } = await workspace(browser)
    await page.goto(browserUrl)
    await click('내 문서')
    await click('새 문서 만들기')
    await title.fill('저장본')
    const saved = await write('저장', 'POST', '/api/documents', 201)
    const path = '/api/documents/' + saved.documentId
    const { revision, content, sourceIds, templateId } = saved
    assert.equal((await api.put(path, { data: { revision, content, sourceIds, templateId, title: '서버 수정' } })).status(), 200)
    await title.fill('복구할 변경')
    await write('저장', 'PUT', path, 409)
    await page.getByText(/다른 곳에서 변경/).waitFor()
    await t.waitFor(async () => assert.ok((await drafts(page)).some(row => row.title === '복구할 변경')), { timeout: 6000 })
    await page.reload()
    await click('복구')
    assert.equal(await title.inputValue(), '복구할 변경')
    assert.equal((await (await api.get(path)).json()).response.title, '서버 수정')
    await page.close()
  })
})

async function drafts(page) {
  return page.evaluate(async () => {
    const read = request => new Promise((resolve, reject) => {
      request.onsuccess = () => resolve(request.result)
      request.onerror = () => reject(request.error)
    })
    const database = await read(indexedDB.open('catchup-document-drafts'))
    try {
      return await read(database.transaction('drafts').objectStore('drafts').getAll())
    } finally {
      database.close()
    }
  })
}

test('offline response reader renders real deltas before completion and excludes partial edits from recovery', {
  skip: !browserUrl,
}, async t => {
  const browser = await requireDisposableApp()
  t.after(() => browser.close())
  const { page, api, click, title } = await workspace(browser)
  const active = await installChatStream(page)
  await page.goto(browserUrl)
  await click('내 문서')
  await click('새 문서 만들기')
  await selectCoverLetter(page)
  await title.fill('중단 확인')
  await click('문항 추가')
  await page.getByLabel('질문', { exact: true }).fill('지원 동기')
  const answer = page.locator('.question-editor textarea').nth(1)
  await answer.fill('직접 쓴 답변')
  const send = async name => {
    await answer.focus()
    await page.getByLabel('메시지').fill('대기/' + name)
    await click('보내기')
    await page.getByRole('button', { name: '중단' }).waitFor()
    await t.waitFor(async () => assert.equal(await answer.inputValue(), '검증한 답변'), { timeout: 6000 })
    assert.equal(active(), 1)
  }
  await send('중지')
  await page.getByText('화면 첫 응답', { exact: true }).waitFor()
  assert.equal(await page.getByRole('button', { name: '저장', exact: true }).isDisabled(), true)
  await t.waitFor(async () => {
    const draft = (await drafts(page)).find(row => row.title === '중단 확인')
    assert.equal(draft?.content.questions[0]?.answer, '직접 쓴 답변')
  }, { timeout: 5000 })
  await click('중단')
  const stopped = page.locator('.document-chat').getByRole('alert')
  await stopped.waitFor()
  assert.equal(await stopped.innerText(), '대화를 중단했어요.')
  await t.waitFor(() => assert.equal(active(), 0))
  await active.release(api)
  assert.equal(await answer.inputValue(), '직접 쓴 답변')
  assert.equal(await page.getByText(/화면 마지막 응답/).count(), 0)
  await send('완료')
  assert.equal(await page.getByText('화면 첫 응답', { exact: true }).count(), 2)
  const outsider = await workspace(browser)
  assert.match(await active.release(outsider.api), /event:\s*error/)
  await outsider.page.close()
  assert.match(await active.release(api, randomUUID()), /event:\s*error/)
  assert.equal(active(), 1)
  assert.match(await active.release(api), /수신 확인됨/)
  await page.getByText(/화면 마지막 응답/).waitFor()
  await page.getByRole('button', { name: 'AI 수정 취소' }).waitFor()
  await t.waitFor(() => assert.equal(active(), 0))
  assert.equal(await answer.inputValue(), '검증한 답변')
  await answer.fill('닫기 전 답변')
  await send('닫기')
  await page.close()
  assert.equal(active(), 0)
})

test('session transitions abort the authenticated response reader and clear private drafts', {
  skip: !browserUrl,
}, async t => {
  const browser = await requireDisposableApp()
  t.after(() => browser.close())
  for (const mode of ['logout', 'replacement', 'expiry']) {
    await t.test(mode, async () => {
      const { page, click, title, api, loginTab } = await workspace(browser, mode === 'replacement')
      const previous = (await (await api.get('/api/auth/me')).json()).response.user_id
      const credentials = testCredentials()
      const other = await browser.newPage()
      const otherApi = testApi(other)
      assert.equal((await otherApi.post('/api/auth/signup', { data: credentials })).status(), 201)
      assert.equal((await otherApi.post('/api/auth/login', { data: credentials })).status(), 200)
      const next = (await (await otherApi.get('/api/auth/me')).json()).response.user_id
      assert.ok(previous && next && previous !== next)
      await other.close()
      const active = await installChatStream(page)
      if (mode === 'expiry') await page.clock.install()
      await page.goto(browserUrl)
      const sibling = loginTab ?? await page.context().newPage()
      if (!loginTab) {
        await sibling.goto(browserUrl)
        await sibling.getByRole('button', { name: '로그아웃', exact: true }).waitFor()
      }
      await click('내 문서')
      await click('새 문서 만들기')
      await selectCoverLetter(page)
      await title.fill('이전 계정 초안')
      await click('문항 추가')
      await page.getByLabel('질문', { exact: true }).fill('이전 계정 질문')
      const answer = page.locator('.question-editor textarea').nth(1)
      await answer.fill('비공개 원본')
      await page.getByLabel('메시지').fill('대기/' + mode)
      await click('보내기')
      await page.getByText('화면 첫 응답', { exact: true }).waitFor()
      await t.waitFor(async () => {
        const draft = (await drafts(page)).find(row => row.title === '이전 계정 초안')
        assert.equal(draft?.content.questions[0]?.answer, '비공개 원본')
      }, { timeout: 6000 })
      assert.equal(active(), 1)
      await page.evaluate(([previous, next]) => new Promise((resolve, reject) => {
        const request = indexedDB.open('catchup-document-drafts')
        request.onerror = () => reject(request.error)
        request.onsuccess = () => {
          const database = request.result
          const transaction = database.transaction('drafts', 'readwrite')
          const store = transaction.objectStore('drafts')
          store.put({ privateSample: '이전 계정 숨은 초안' }, [previous, '54321'])
          store.put({ preserved: '다른 계정 초안' }, [next, '12345'])
          transaction.oncomplete = () => { database.close(); resolve() }
          transaction.onabort = () => { database.close(); reject(transaction.error) }
        }
      }), [previous, next])
      assert.ok((await drafts(page)).some(row => row.privateSample))
      if (mode === 'logout') {
        await sibling.getByRole('button', { name: '로그아웃', exact: true }).click()
        await page.getByRole('button', { name: '로그인', exact: true }).waitFor()
        assert.equal((await api.get('/api/auth/me')).status(), 401)
      } else if (mode === 'replacement') {
        await sibling.getByLabel('이메일', { exact: true }).fill(credentials.email)
        await sibling.getByLabel('비밀번호', { exact: true }).fill(credentials.password)
        const pending = sibling.waitForResponse(r => new URL(r.url()).pathname === '/api/auth/login')
        await sibling.getByRole('button', { name: '로그인', exact: true }).click()
        assert.equal((await pending).status(), 200)
        assert.equal((await (await api.get('/api/auth/me')).json()).response.user_id, next)
        await t.waitFor(() => assert.equal(active(), 0), { timeout: 5000 })
        await page.getByRole('button', { name: '새 문서 만들기' }).or(page.getByRole('button', { name: '로그아웃' }))
          .or(page.locator('.document-workspace')).first().waitFor()
      } else {
        await page.clock.fastForward(65 * 60 * 1000)
        await page.getByRole('button', { name: '로그인', exact: true }).waitFor()
      }
      await t.waitFor(() => assert.equal(active(), 0), { timeout: 5000 })
      await t.waitFor(async () => assert.deepEqual((await drafts(page)).filter(row => typeof row === 'object'),
        [{ preserved: '다른 계정 초안' }]), { timeout: 5000 })
      if (mode === 'expiry') await page.clock.setFixedTime(new Date())
      if (mode !== 'replacement') assert.equal((await api.post('/api/auth/login', { data: credentials })).status(), 200)
      assert.equal((await (await api.get('/api/auth/me')).json()).response.user_id, next)
      const verifyPrivacy = async () => {
        const fields = await page.locator('input,textarea,select,[contenteditable]').evaluateAll(nodes =>
          nodes.map(node => node.value ?? node.textContent))
        const rows = await drafts(page)
        assert.ok(rows.some(row => row.preserved === '다른 계정 초안'))
        const snapshot = JSON.stringify([await page.locator('body').innerText(), fields, rows])
        assert.doesNotMatch(snapshot, /이전 계정|화면 첫 응답|화면 마지막 응답|비공개 원본|검증한 답변/)
      }
      await verifyPrivacy()
      await page.goto(browserUrl)
      await click('내 문서')
      await click('새 문서 만들기')
      await selectCoverLetter(page)
      await title.fill('새 문서')
      await click('문항 추가')
      await page.getByLabel('질문', { exact: true }).fill('새 질문')
      await answer.fill('새 수동 답변')
      await page.getByLabel('메시지').fill('대기/새-' + mode)
      await click('보내기')
      await page.getByText('신규 첫 응답', { exact: true }).waitFor()
      await t.waitFor(async () => assert.equal(await answer.inputValue(), '새 답변'))
      for (const staleField of ['both', 'sessionId', 'requestId']) {
        await active.replay(staleField)
        await verifyPrivacy()
        assert.equal(active(), 1)
        assert.equal(await answer.inputValue(), '새 답변')
        await page.getByText('신규 첫 응답', { exact: true }).waitFor()
        t.diagnostic(mode + ' rejected stale ' + staleField)
      }
      assert.match(await active.release(api), /수신 확인됨/)
      await page.getByText(/신규 마지막 응답/).waitFor()
      await page.getByRole('button', { name: 'AI 수정 취소' }).waitFor()
      await t.waitFor(() => assert.equal(active(), 0))
      assert.equal(await answer.inputValue(), '새 답변')
      await verifyPrivacy()
      await page.context().close()
    })
  }
})

import assert from 'node:assert/strict'
import { test } from 'node:test'
import { fileURLToPath } from 'node:url'
import { launchMockBrowser, mockBrowserUrl } from './browserGuard.cjs'
import { mockAccount } from './account.cjs'
import { createDocumentChat } from '../src/documentChat.js'

const request = { sessionId: crypto.randomUUID(), requestId: crypto.randomUUID(),
  content: { schemaVersion: 1, questions: [] }, documentType: 'COVER_LETTER', message: '개발' }

function event(type, data = {}) {
  const { sessionId, requestId } = request
  return 'event:' + type + '\r\ndata:' + JSON.stringify({ sessionId, requestId, ...data }) + '\r\n\r\n'
}

function stream(text) {
  return new Response(new ReadableStream({
    start(controller) {
      for (const byte of new TextEncoder().encode(text)) controller.enqueue(Uint8Array.of(byte))
      controller.close()
    },
  }), { headers: { 'Content-Type': 'text/event-stream;charset=UTF-8' } })
}

const edit = event('started') + event('edit_started') + event('document_operation',
  { operation: { type: 'UPDATE_ANSWER', answer: '개발' } })

test('handles split Korean frames, applies before commit and only sends committed memory', async t => {
  const requests = []
  t.mock.method(globalThis, 'fetch', async (path, options) => {
    assert.equal(path, '/api/documents/chat')
    assert.equal(options.headers['X-Catchup-Request'], '1')
    requests.push(JSON.parse(options.body))
    return stream(edit + event('completed', { requestId: 'late' })
      + event('question', { question: '기간?', options: ['1년'], allowFreeInput: true }) + event('completed'))
  })
  const seen = []
  const chat = createDocumentChat({
    async onEvent(data) {
      if (data.type === 'document_operation') await new Promise(resolve => setImmediate(resolve))
      seen.push(data.question || data.type)
    },
    onCommit: () => seen.push('commit'), onRestore: assert.fail,
  })
  await chat.send(request)
  assert.deepEqual(seen, ['started', 'edit_started', 'document_operation', '기간?', 'completed', 'commit'])
  await chat.send({ ...request, message: '직접 답변' })
  chat.reset()
  await chat.send(request)
  assert.equal(requests[1].history[0].message, '개발')
  assert.equal(requests[1].history[0].events[0].question, '기간?')
  assert.deepEqual(requests[2].history, [])
})

test('restores on error, incomplete stream, invalid order, apply failure or unauthenticated request', async t => {
  const responses = [stream(edit + event('error', { code: 'FAILED' })), stream(edit),
    stream(event('completed')), stream(edit + event('completed')), Response.json({}, { status: 401 })]
  t.mock.method(globalThis, 'fetch', async () => responses.shift())
  let restores = 0
  const chat = createDocumentChat({
    onEvent(data) {
      if (restores === 3 && data.type === 'document_operation') throw new Error('apply failed')
    },
    onRestore() { restores++ }, onCommit: assert.fail,
  })
  for (let index = 0; index < 5; index++) await assert.rejects(chat.send(request))
  assert.equal(restores, 5)
})

test('stop waits for rollback and reset discards stale continuations', async t => {
  t.mock.method(globalThis, 'fetch', async () => stream(edit + event('completed')))
  const rollback = Promise.withResolvers()
  const restoring = Promise.withResolvers()
  let restores = 0
  const chat = createDocumentChat({
    onEvent(data) {
      if (data.type === 'document_operation') {
        if (!restores) chat.stop()
        else chat.reset()
      }
    },
    async onRestore() {
      restores++
      restoring.resolve()
      await rollback.promise
    },
    onCommit: assert.fail,
  })
  const result = chat.send(request)
  await restoring.promise
  await assert.rejects(chat.send(request), /진행 중/)
  rollback.resolve()
  await assert.rejects(result, { name: 'AbortError' })
  await assert.rejects(chat.send(request), { name: 'AbortError' })
  assert.equal(restores, 1)
})

// The chat module is consumed by the document workspace in a later change.
// Exercise it in an offline browser without mounting the legacy editor.
test('browser carries GUIDE confirmation in memory and restores an interrupted SSE edit', {
  skip: !mockBrowserUrl, timeout: 30000,
}, async t => {
  const browser = await launchMockBrowser()
  t.after(() => browser.close())
  const page = await browser.newPage()
  await page.route(mockBrowserUrl + '/', route => route.fulfill({ contentType: 'text/html', body: '<!doctype html>' }))
  for (const file of ['apiFetch.js', 'documentChat.js']) {
    await page.route(mockBrowserUrl + '/assets/' + file, route => route.fulfill({
      path: fileURLToPath(new URL('../src/' + file, import.meta.url)), contentType: 'text/javascript',
    }))
  }
  const requests = []
  await page.route(mockBrowserUrl + '/api/documents/chat', async route => {
    const post = route.request()
    const body = post.postDataJSON()
    requests.push({ body, method: post.method(), header: post.headers()['x-catchup-request'] })
    const ids = { requestId: body.requestId, sessionId: body.sessionId }
    const start = event('started', ids)
    const question = event('question', { ...ids, question: '가이드를 적용할까요?', guideVersion: '42@v1',
      options: ['가이드 적용', '대화 유지'], allowFreeInput: true })
    const operation = event('edit_started', ids) + event('document_operation',
      { ...ids, operation: { type: 'UPDATE_ANSWER', answer: body.message } })
    await route.fulfill({ contentType: 'text/event-stream',
      body: start + (requests.length === 1 ? question : operation)
        + (requests.length === 3 ? '' : event('completed', ids)) })
  })
  await page.goto('/')
  const result = await page.evaluate(async input => {
    const { createDocumentChat } = await import('/assets/documentChat.js')
    let answer = ''
    let saved = ''
    let option
    let restored = false
    const chat = createDocumentChat({
      onEvent(data) {
        if (data.type === 'question') option = data.options[0]
        if (data.type === 'document_operation') answer = data.operation.answer
      },
      onCommit() { saved = answer },
      onRestore() { answer = saved; restored = true },
    })
    const send = message => chat.send({ ...input, requestId: crypto.randomUUID(), message, context: { sourceIds: [42] } })
    await send('작성')
    await send(option)
    try {
      await send('확정 전 답변')
    } catch {
      return { answer, saved, restored }
    }
  }, request)
  assert.deepEqual(result, { answer: '가이드 적용', saved: '가이드 적용', restored: true })
  assert.equal(requests.length, 3)
  assert.ok(requests.every(item => item.method === 'POST' && item.header === '1'))
  assert.equal(requests[1].body.history[0].events[0].guideVersion, '42@v1')
  assert.deepEqual(requests[1].body.context.sourceIds, [42])
})

test('renders the edited page once for review and retains only one text turn', async t => {
  const pageId = crypto.randomUUID()
  const initial = { ...request, documentType: 'RESUME', selection: { pageId },
    content: { pages: [{ pageId, blocks: [] }] }, context: { sourceIds: [3] } }
  const updated = { pages: [{ pageId, blocks: [{ type: 'TEXT', text: '수정' }] }] }
  const requests = []
  const commits = []
  t.mock.method(globalThis, 'fetch', async (_, options) => {
    const body = JSON.parse(options.body)
    requests.push(body)
    const ids = { requestId: body.requestId }
    const editEvents = event('edit_started', ids) + event('document_operation', { ...ids, operation: { type: 'ADD_BLOCK' } })
    return stream(event('started', ids) + (requests.length === 1 ? editEvents : '')
      + event('message_delta', { ...ids, text: '확인', pageImage: 'private' }) + event('completed', ids))
  })
  const chat = createDocumentChat({ onEvent() {}, onRestore: assert.fail, onCommit: ids => commits.push(ids) })
  const visualTurn = {
    render(content, selection, signal) {
      assert.equal(signal.aborted, false)
      assert.deepEqual(selection, { pageId })
      return { pageId, pageImage: 'data:image/jpeg;base64,' + (content === updated ? 'AQ==' : 'AA=='), diagnostics: [] }
    },
    beginReview(ids, requestId) {
      assert.equal(ids.requestId, initial.requestId)
      assert.equal(commits.length, 0)
      return { requestId, content: updated }
    },
  }
  await chat.send(initial, visualTurn)
  assert.equal(requests.length, 2)
  const [first, review] = requests
  assert.equal(first.context.visual.phase, 'initial')
  assert.equal(review.context.visual.phase, 'review')
  assert.notEqual(first.context.visual.pageImage, review.context.visual.pageImage)
  assert.notEqual(first.requestId, review.requestId)
  assert.deepEqual(review.content, updated)
  assert.deepEqual(review.history, [])
  assert.deepEqual(commits, [{ sessionId: request.sessionId, requestId: review.requestId }])
  await chat.send({ ...initial, requestId: crypto.randomUUID() }, visualTurn)
  assert.equal(requests.length, 3)
  assert.equal(requests[2].history.length, 1)
  assert.equal(requests[2].history[0].events.length, 2)
  assert.doesNotMatch(JSON.stringify(requests[2].history), /pageImage|base64/)
})

test('stopping during review rendering restores the review lock without sending a second POST', async t => {
  const pageId = crypto.randomUUID()
  let posts = 0
  let restored
  let reviewId
  t.mock.method(globalThis, 'fetch', async () => {
    posts++
    return stream(edit + event('completed'))
  })
  const chat = createDocumentChat({ onEvent() {}, onCommit: assert.fail, onRestore(ids) { restored = ids } })
  await assert.rejects(chat.send({ ...request, selection: { pageId } }, {
    render() {
      if (reviewId) chat.stop()
      return { pageId, pageImage: 'data:image/jpeg;base64,AA==', diagnostics: [] }
    },
    beginReview(ids, requestId) {
      reviewId = requestId
      return { ...ids, requestId }
    },
  }), { name: 'AbortError' })
  assert.equal(posts, 1)
  assert.deepEqual(restored, { sessionId: request.sessionId, requestId: reviewId })
})

test('workspace reviews the rendered selection and undoes both streams together', { skip: !mockBrowserUrl }, async t => {
  const browser = await launchMockBrowser()
  t.after(() => browser.close())
  const page = await browser.newPage()
  page.setDefaultTimeout(5000)
  const attempts = []
  const review = Promise.withResolvers()
  await page.route(mockBrowserUrl + '/api/**', async route => {
    const path = new URL(route.request().url()).pathname
    const ok = response => route.fulfill({ json: { error: null, response } })
    if (path !== '/api/documents/chat') {
      const items = path === '/api/sources' ? [{ sourceId: 3, sourceType: 'REFERENCE', name: '합성 레퍼런스' }] : []
      return ok({ items, pageNumber: 1, totalPages: 1 })
    }
    const body = route.request().postDataJSON()
    attempts.push(body)
    const { sessionId, requestId, selection } = body
    const ids = { sessionId, requestId }
    if (attempts.length > 2) return route.fulfill({ status: 503, json: { error: 'AI_GENERATION_TIMEOUT' } })
    if (attempts.length === 2) await review.promise
    const changes = attempts.length === 1 ? { text: '초안' } : { text: '검토 결과', height: 2 }
    const operation = { type: 'UPDATE_BLOCK', ...selection, changes }
    return route.fulfill({ contentType: 'text/event-stream', body: event('started', ids) + event('edit_started', ids)
      + event('document_operation', { ...ids, operation }) + event('completed', ids) })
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
  await page.locator('.document-settings').getByRole('button', { name: '레퍼런스' }).click()
  await page.getByLabel('합성 레퍼런스', { exact: true }).check()
  await click('완료')
  await page.getByLabel('메시지').fill('반영해 줘')
  await click('보내기')
  await page.getByText('편집 결과 검토 중', { exact: true }).waitFor()
  await page.getByText(/페이지 전체 이미지를 AI에/).waitFor()
  review.resolve()
  await page.getByText('검토 결과', { exact: true }).waitFor()
  await page.getByText('글자가 잘리는 곳이 있는지 확인해 주세요.').waitFor()
  assert.equal(await page.locator('.chat-progress').count(), 0)
  assert.deepEqual(attempts.map(body => body.context.visual.phase), ['initial', 'review'])
  assert.deepEqual(attempts[1].selection, attempts[0].selection)
  assert.equal(attempts[1].content.pages[0].blocks[0].text, '초안')
  assert.notEqual(attempts[0].context.visual.pageImage, attempts[1].context.visual.pageImage)
  await click('AI 수정 취소')
  assert.equal(await text.innerText(), '저장 전 내용')
  assert.equal(await button('AI 수정 취소').count(), 0)
  await page.getByLabel('메시지').fill('다시 반영')
  await click('보내기')
  await page.locator('.document-chat [role=alert]').filter({ hasText: '새로 요청' }).waitFor()
  assert.equal(await button('대화 다시 시도').count(), 0)
  assert.equal(attempts.length, 3)
})

test('a final capture failure restores both edits with Korean guidance and no third request', async t => {
  const pageId = crypto.randomUUID()
  const posts = []
  const rendered = []
  const corrected = { pages: [{ pageId, blocks: [] }] }
  let restored
  t.mock.method(globalThis, 'fetch', async (_, options) => {
    const { requestId } = JSON.parse(options.body)
    posts.push(requestId)
    return stream(event('started', { requestId }) + event('edit_started', { requestId })
      + event('document_operation', { requestId, operation: { type: 'UPDATE_BLOCK' } }) + event('completed', { requestId }))
  })
  const chat = createDocumentChat({ onEvent() {}, onCommit: assert.fail, onRestore(ids) { restored = ids } })
  await assert.rejects(chat.send({ ...request, selection: { pageId } }, {
    beginReview(ids, requestId) { return { ...ids, requestId, content: {} } },
    currentContent: () => corrected,
    render(content) {
      rendered.push(content)
      if (content === corrected) throw new Error('Invalid asset URL')
      return { pageId, pageImage: 'data:image/jpeg;base64,AA==', diagnostics: [] }
    },
  }), /페이지 이미지를 만들지 못했어요/)
  assert.equal(posts.length, 2)
  assert.deepEqual(rendered, [request.content, {}, corrected])
  assert.equal(restored.requestId, posts[1])
})

test('a saved document waits for every selected source and recovers visual chat after lookup failure', { skip: !mockBrowserUrl }, async t => {
  const browser = await launchMockBrowser()
  t.after(() => browser.close())
  const page = await browser.newPage()
  page.setDefaultTimeout(6000)
  const pageId = crypto.randomUUID()
  const saved = { documentId: 41, revision: 1, documentType: 'RESUME', title: '저장한 이력서',
    sourceIds: [3, 4], templateId: null, updatedAt: new Date().toISOString(),
    content: { schemaVersion: 1, pages: [{ pageId, blocks: [] }] } }
  const posts = []
  const lookup = Promise.withResolvers()
  let opened = false
  let attempt = 0
  await page.route(mockBrowserUrl + '/api/**', async route => {
    const path = new URL(route.request().url()).pathname
    const ok = response => route.fulfill({ json: { error: null, response } })
    const list = items => ok({ items, pageNumber: 1, totalPages: 1 })
    if (path === '/api/documents') return list([saved])
    if (path === '/api/documents/41') {
      opened = true
      return ok(saved)
    }
    if (path === '/api/sources' && opened) {
      attempt++
      if (attempt === 1) {
        await lookup.promise
        return route.fulfill({ status: 503, json: {} })
      }
      const items = [{ sourceId: 3, sourceType: 'OTHER_TEXT', name: '합성 자료' }]
      if (attempt >= 3) items.push({ sourceId: 4, sourceType: 'REFERENCE', name: '합성 레퍼런스' })
      return list(items)
    }
    if (path === '/api/documents/chat') {
      const body = route.request().postDataJSON()
      posts.push(body)
      const { sessionId, requestId } = body
      const ids = { sessionId, requestId }
      return route.fulfill({ contentType: 'text/event-stream', body: event('started', ids)
        + event('message_delta', { ...ids, text: '자료 확인 완료' }) + event('completed', ids) })
    }
    return list([])
  })
  await mockAccount(page)
  await page.goto(mockBrowserUrl)
  const button = name => page.getByRole('button', { name, exact: true })
  await button('내 문서').click()
  await page.getByText(saved.title, { exact: true }).click()
  const input = page.getByLabel('메시지')
  await input.fill('반영해 줘')
  await page.getByText('선택한 자료를 확인하고 있어요.').waitFor()
  assert.ok(await button('보내기').isDisabled())
  await page.locator('.document-chat form').evaluate(form => form.requestSubmit())
  lookup.resolve()
  const reload = button('자료 다시 불러오기')
  await reload.waitFor()
  assert.ok(await button('보내기').isDisabled())
  await reload.click()
  await page.getByText('선택한 자료를 확인할 수 없어요.', { exact: false }).waitFor()
  assert.ok(await button('보내기').isDisabled())
  assert.equal(await input.inputValue(), '반영해 줘')
  assert.equal(posts.length, 0)
  await reload.click()
  await button('보내기').click()
  await page.getByText('자료 확인 완료').waitFor()
  assert.equal(posts.length, 1)
  assert.equal(posts[0].context.visual.phase, 'initial')
  assert.equal(posts[0].context.visual.pageId, pageId)
  assert.deepEqual(posts[0].context.sourceIds, saved.sourceIds)
})

test('silent fetch times out, rolls back once and ignores a late response', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const late = Promise.withResolvers()
  const calls = []
  t.mock.method(globalThis, 'fetch', (_, options) => {
    calls.push(options)
    return calls.length === 1 ? late.promise : stream(event('started') + event('completed'))
  })
  const actions = []
  const chat = createDocumentChat({
    onEvent: value => actions.push(value.type), onRestore: () => actions.push('restore'), onCommit: () => actions.push('commit'),
  })
  const pending = chat.send(request)
  t.mock.timers.tick(150000)
  assert.equal(calls[0].signal.aborted, true)
  await assert.rejects(pending, /응답 시간/)
  await chat.send(request)
  late.resolve(stream(edit + event('completed')))
  await new Promise(resolve => setImmediate(resolve))
  assert.deepEqual(actions, ['restore', 'started', 'completed', 'commit'])
  assert.deepEqual(JSON.parse(calls[1].body).history, [])
})

test('long progressing SSE can finish, but valid deltas cannot extend the absolute deadline', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  let writer
  let received
  t.mock.method(globalThis, 'fetch', async () => new Response(new ReadableStream({
    start(controller) { writer = controller },
  }), { headers: { 'Content-Type': 'text/event-stream' } }))
  const actions = []
  const chat = createDocumentChat({
    onEvent: () => received.resolve(), onRestore: () => actions.push('restore'), onCommit: () => actions.push('commit'),
  })
  async function push(frame) {
    received = Promise.withResolvers()
    writer.enqueue(new TextEncoder().encode(frame))
    await received.promise
  }
  for (const complete of [true, false]) {
    const result = chat.send(request)
    await push(event('started'))
    for (let i = 0; i < 2; i++) {
      t.mock.timers.tick(110000)
      await push(event('message_delta', { text: '진행' }))
    }
    if (complete) {
      await push(event('completed'))
      await result
    } else {
      t.mock.timers.tick(40000)
      await assert.rejects(result, /응답 시간/)
    }
  }
  assert.deepEqual(actions, ['commit', 'restore'])
})

test('workspace restores the draft and unlocks after a stalled or broken SSE', { skip: !mockBrowserUrl }, async t => {
  const browser = await launchMockBrowser()
  t.after(() => browser.close())
  const page = await browser.newPage()
  page.setDefaultTimeout(5000)
  await page.clock.install()
  await page.route(mockBrowserUrl + '/api/**', route => route.fulfill({
    json: { error: null, response: { items: [], pageNumber: 1, totalPages: 1 } },
  }))
  await mockAccount(page)
  await page.goto(mockBrowserUrl)
  await page.evaluate(() => {
    const original = window.fetch
    window.fetch = async (url, options) => {
      if (url !== '/api/documents/chat') return original(url, options)
      const { sessionId, requestId, selection } = JSON.parse(options.body)
      const frame = (type, fields = {}) => 'event:' + type + '\ndata:' + JSON.stringify({ sessionId, requestId, ...fields }) + '\n\n'
      return new Response(new ReadableStream({
        start(controller) {
          window.disconnect = () => controller.error(new TypeError('network error'))
          controller.enqueue(new TextEncoder().encode(frame('started')))
          window.sendFrame = (type, fields) => controller.enqueue(new TextEncoder().encode(frame(type, fields)))
          window.startEdit = () => controller.enqueue(new TextEncoder().encode(frame('edit_started') +
            frame('document_operation', { operation: { type: 'UPDATE_BLOCK', ...selection, changes: { text: '미확정' } } })))
        },
        cancel() { window.cancelled = true },
      }), { headers: { 'Content-Type': 'text/event-stream' } })
    }
  })
  const button = name => page.getByRole('button', { name, exact: true })
  for (const name of ['내 문서', '새 문서 만들기', '텍스트 추가']) await button(name).click()
  const text = page.locator('.ProseMirror')
  await text.fill('이전 초안')
  const progress = page.locator('.chat-progress')
  for (const mode of ['timeout', 'disconnect', 'stop']) {
    await page.getByLabel('메시지').fill(mode === 'timeout' ? '긴 대화 내용\n'.repeat(45) : mode)
    await button('보내기').click()
    await progress.filter({ hasText: '답변 준비 중' }).waitFor()
    assert.equal(await progress.locator('[aria-hidden=true] i').count(), 3)
    assert.ok(await page.locator('.document-messages').evaluate(list =>
      Math.abs(list.scrollHeight - list.clientHeight - list.scrollTop) < 1))
    if (mode === 'stop') {
      await page.emulateMedia({ reducedMotion: 'reduce' })
      assert.equal(await progress.evaluate(row => row.getAnimations({ subtree: true }).length), 0)
    }
    if (mode === 'disconnect') {
      await page.evaluate(() => window.sendFrame('question', { question: '계속할까요?', options: [], allowFreeInput: true }))
      await page.getByText('계속할까요?').waitFor()
    } else {
      await page.evaluate(() => window.sendFrame('message_delta', { text: '문장을 확인했어요.' }))
      await page.getByText('문장을 확인했어요.', { exact: true }).last().waitFor()
      await page.evaluate(() => window.sendFrame('message_delta', { text: ' 수정할게요.' }))
      await page.getByText('문장을 확인했어요. 수정할게요.').last().waitFor()
    }
    assert.equal(await progress.count(), 0)
    await page.evaluate(() => window.startEdit())
    await progress.filter({ hasText: '문서 편집 중' }).waitFor()
    await page.getByText('미확정', { exact: true }).first().waitFor()
    if (mode === 'timeout') await page.clock.fastForward(151000)
    else if (mode === 'disconnect') await page.evaluate(() => window.disconnect())
    else await button('중단').click()
    const notice = { timeout: '응답 시간', disconnect: '연결이 끊겼어요', stop: '중단' }
    await page.locator('.document-chat [role=alert]').filter({ hasText: notice[mode] }).waitFor()
    await button('보내기').waitFor()
    assert.equal(await progress.count(), 0)
    assert.equal(await text.innerText(), '이전 초안')
    assert.equal(await button('AI 수정 취소').count(), 0)
    if (mode === 'timeout') assert.ok(await page.evaluate(() => window.cancelled))
  }
})

test('review gets its own deadline and restores with the review ID if it stalls', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const pageId = crypto.randomUUID()
  const reviewing = Promise.withResolvers()
  const restores = []
  t.mock.method(globalThis, 'fetch', async (_, options) => {
    const body = JSON.parse(options.body)
    if (body.context.visual.phase === 'initial') {
      t.mock.timers.tick(119000)
      return stream(edit + event('completed'))
    }
    reviewing.resolve(body.requestId)
    return new Response(new ReadableStream(), { headers: { 'Content-Type': 'text/event-stream' } })
  })
  const chat = createDocumentChat({ onEvent() {}, onCommit: assert.fail, onRestore: ids => restores.push(ids) })
  const result = chat.send({ ...request, selection: { pageId } }, {
    render: () => ({ pageId, pageImage: 'synthetic', diagnostics: [] }),
    beginReview: (_, requestId) => ({ requestId }),
  })
  const reviewId = await reviewing.promise
  t.mock.timers.tick(145000)
  await new Promise(resolve => setImmediate(resolve))
  assert.deepEqual(restores, [])
  t.mock.timers.tick(5000)
  await assert.rejects(result, /응답 시간/)
  assert.deepEqual(restores, [{ sessionId: request.sessionId, requestId: reviewId }])
})

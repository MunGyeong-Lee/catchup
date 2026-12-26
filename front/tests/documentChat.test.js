import assert from 'node:assert/strict'
import { test } from 'node:test'
import { fileURLToPath } from 'node:url'
import { launchMockBrowser, mockBrowserUrl } from './browserGuard.cjs'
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

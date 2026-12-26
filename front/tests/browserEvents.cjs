const assert = require('node:assert/strict')
const { randomUUID } = require('node:crypto')
const { origin: browserUrl, applicationFor } = require('./browserProxy.cjs')

// Offline browser only. The binding supplies the real authenticated server bytes to the
// app's response reader, without exposing a port, cookie or verification token to page code.
async function installChatStream(page) {
  const app = applicationFor(page)
  const path = '/api/documents/chat'
  const active = new Map()
  let lastDelta
  let current
  const stopAll = () => {
    for (const controller of active.values()) controller.abort()
    active.clear()
  }
  page.once('close', stopAll)
  page.on('framenavigated', frame => { if (frame === page.mainFrame()) stopAll() })
  app.signal.addEventListener('abort', stopAll, { once: true })
  page.once('close', () => app.signal.removeEventListener('abort', stopAll))
  await page.exposeBinding('__documentStream', async ({ frame }, id, body) => {
    if (frame !== page.mainFrame() || new URL(frame.url()).origin !== browserUrl) throw new Error('Wrong frame')
    if (body === null) {
      active.get(id)?.abort()
      active.delete(id)
      return
    }
    if (active.size || typeof body !== 'string' || Buffer.byteLength(body) > 1024 * 1024 ||
        JSON.parse(body).requestId !== id) throw new Error('Invalid document stream')
    const input = JSON.parse(body)
    current = { id, sessionId: input.sessionId }
    input.context.testRequestId = id
    body = JSON.stringify(input)
    if (Buffer.byteLength(body) > 1024 * 1024) throw new Error('Too much data')
    let transcript = ''
    const controller = new AbortController()
    active.set(id, controller)
    try {
      const cookies = await page.context().cookies(browserUrl + path)
      const headers = { accept: 'text/event-stream', origin: app.origin, 'x-catchup-request': '1',
        'content-type': 'application/json', 'content-length': Buffer.byteLength(body),
        cookie: cookies.map(item => item.name + '=' + item.value).join('; ') }
      let bytes = 0
      const result = await app.send('POST', path, headers, Buffer.from(body), {
        signal: AbortSignal.any([controller.signal, AbortSignal.timeout(20000)]),
        async onChunk(chunk) {
          bytes += Buffer.byteLength(chunk)
          if (bytes > 1024 * 1024) throw new Error('Too much data')
          if (active.get(id) !== controller) return
          transcript += chunk
          if (!lastDelta && /검증한 답변[^\n]*\r?\n\r?\n/.test(transcript)) {
            lastDelta = { ...current, chunk: transcript.slice(transcript.indexOf('event:message_delta')) }
          }
          await frame.evaluate(data => window.dispatchEvent(new CustomEvent('documentChunk', { detail: data })),
            { id, chunk }).catch(() => controller.abort())
        },
      })
      if (result) throw new Error('Expected authenticated SSE')
    } finally {
      if (active.get(id) === controller) active.delete(id)
    }
  })
  await page.addInitScript(() => {
    const original = window.fetch
    window.fetch = async (url, options) => {
      if (url !== '/api/documents/chat' || options?.method !== 'POST') return original(url, options)
      if (new Headers(options.headers).get('x-catchup-request') !== '1') throw new Error('Missing request header')
      const id = JSON.parse(options.body).requestId
      const signal = options.signal
      let finish
      const stream = new ReadableStream({
        start(controller) {
          let ended = false
          const deliver = event => {
            if (!ended && event.detail.id === id) {
              controller.enqueue(new TextEncoder().encode(event.detail.chunk))
              event.detail.enqueued = true
            }
          }
          const abort = () => {
            window.__documentStream(id, null).catch(() => {})
            finish(new DOMException('Cancelled', 'AbortError'))
          }
          finish = error => {
            if (ended) return
            ended = true
            window.removeEventListener('documentChunk', deliver)
            signal.removeEventListener('abort', abort)
            if (error) controller.error(error)
            else controller.close()
          }
          window.addEventListener('documentChunk', deliver)
          signal.addEventListener('abort', abort, { once: true })
          window.__documentStream(id, options.body).then(() => finish(), finish)
        },
      })
      return new Response(stream, { headers: { 'Content-Type': 'text/event-stream' } })
    }
  })
  const count = () => active.size
  count.release = async (api, requestId = current.id) => {
    const result = await api.post(path, { data: {
      sessionId: randomUUID(), requestId: randomUUID(), documentType: 'COVER_LETTER',
      content: { schemaVersion: 1, questions: [] }, message: '수신 확인', context: { testRequestId: requestId }, history: [],
    } })
    assert.equal(result.status(), 200)
    return result.text()
  }
  count.replay = async staleField => {
    assert.ok(active.has(current.id))
    assert.notEqual(lastDelta.id, current.id)
    assert.notEqual(lastDelta.sessionId, current.sessionId)
    for (const value of [lastDelta.id, lastDelta.sessionId, '화면 첫 응답', '검증한 답변']) {
      assert.ok(lastDelta.chunk.includes(value))
    }
    const chunk = staleField === 'sessionId' ? lastDelta.chunk.replaceAll(lastDelta.id, current.id)
      : staleField === 'requestId' ? lastDelta.chunk.replaceAll(lastDelta.sessionId, current.sessionId)
        : lastDelta.chunk
    const payloads = [...chunk.matchAll(/^data:\s*(.+)$/gm)].map(match => JSON.parse(match[1]))
    assert.ok(payloads.length > 0)
    for (const payload of payloads) {
      assert.equal(payload.sessionId, staleField === 'requestId' ? current.sessionId : lastDelta.sessionId)
      assert.equal(payload.requestId, staleField === 'sessionId' ? current.id : lastDelta.id)
    }
    assert.equal(await page.evaluate(async detail => {
      window.dispatchEvent(new CustomEvent('documentChunk', { detail }))
      await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))
      return detail.enqueued
    }, { id: current.id, chunk }), true)
  }
  return count
}

// Chromium may reinterpret text/event-stream as a legacy charset in the DevTools
// response body. Read the same bytes as the editor without consuming its stream.
async function captureChatEvents(page) {
  await page.evaluate(() => {
    const originalFetch = window.fetch
    window.fetch = async (...args) => {
      const [url, options] = args
      if (url !== '/api/documents/chat' || options?.method !== 'POST') return originalFetch(...args)
      window.fetch = originalFetch
      const response = await originalFetch(...args)
      // The editor aborts on an error event. Finish reading the buffered fixture before that abort.
      window.nextChatBody = await response.clone().arrayBuffer()
      return response
    }
  })
}

async function readChatEvents(page, response) {
  assert.match(response.headers()['content-type'], /^text\/event-stream(?:;|$)/)
  const request = response.request().postDataJSON()
  await page.waitForFunction(() => window.nextChatBody instanceof ArrayBuffer)
  const stream = await page.evaluate(() => {
    const bytes = window.nextChatBody
    delete window.nextChatBody
    return new TextDecoder('utf-8', { fatal: true }).decode(bytes)
  })
  const frames = stream.replaceAll('\r\n', '\n').split('\n\n')
  assert.equal(frames.pop(), '')
  return frames.map(frame => {
    const [event, ...lines] = frame.split('\n')
    assert.match(event, /^event: *\w+$/)
    const data = JSON.parse(lines.map(line => {
      assert.match(line, /^data:/)
      return line.slice(5)
    }).join('\n'))
    assert.equal(data.sessionId, request.sessionId)
    assert.equal(data.requestId, request.requestId)
    return { type: event.slice(6).trim(), data }
  })
}

module.exports = { installChatStream, captureChatEvents, readChatEvents }

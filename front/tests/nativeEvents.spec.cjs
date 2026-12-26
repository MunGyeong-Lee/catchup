const { once } = require('node:events')
const { createServer } = require('node:http')
const { test } = require('node:test')
const assert = require('node:assert/strict')
const { browserUrl, requireDisposableApp } = require('./browserGuard.cjs')
const { applicationFor } = require('./browserProxy.cjs')
const { randomUUID } = require('node:crypto')
const { loginFixture, testApi } = require('./account.cjs')

test('authenticated document POST delivers a delta before completion only to its session', {
  skip: !browserUrl, timeout: 150000,
}, async t => {
  const browser = await requireDisposableApp()
  t.after(() => browser.close())
  const page = await browser.newPage()
  const other = await browser.newPage()
  await loginFixture(page)
  await loginFixture(other)
  await t.test('only the owner can release a pending response', () =>
    checkStreaming(page, testApi(page), testApi(other)))
  await t.test('server logout ends an open POST within five seconds without further events', scenario =>
    checkStreaming(page, testApi(page), testApi(other), { logout: true, scenario }))
})

// A second authenticated POST releases the provider only after the first delta reaches this client.
async function checkStreaming(page, api, otherApi, { logout = false, scenario } = {}) {
  const app = applicationFor(page)
  const path = '/api/documents/chat'
  const cookies = await page.context().cookies(browserUrl + path)
  const input = { message: '점진 수신', documentType: 'RESUME', content: { schemaVersion: 1, pages: [] },
    sessionId: randomUUID(), requestId: randomUUID(), context: { sourceIds: [] }, history: [] }
  input.context.testRequestId = input.requestId
  const body = Buffer.from(JSON.stringify(input))
  let received = false
  let events = ''
  const timeout = AbortSignal.timeout(20000)
  let logoutStartedAt
  let logoutAt
  let beforeLogout
  const result = await app.send('POST', path, { origin: app.origin, accept: 'text/event-stream',
    cookie: cookies.map(item => item.name + '=' + item.value).join('; '),
    'x-catchup-request': '1', 'content-type': 'application/json', 'content-length': body.length }, body, {
    signal: timeout,
    async onChunk(chunk) {
      events += chunk
      if (!received && /첫 응답[^\n]*\r?\n\r?\n/.test(events)) {
        assert.doesNotMatch(events, /마지막 응답|event:completed/)
        received = true
        if (logout) {
          // Leave this HTTP reader open. Only the server may terminate the stream.
          beforeLogout = events
          logoutStartedAt = performance.now()
          const response = await api.post('/api/auth/logout')
          logoutAt = performance.now()
          assert.equal(response.status(), 200)
          return
        }
        const receipt = () => ({ data: { ...input, message: '수신 확인', requestId: randomUUID() } })
        const denied = await otherApi.post(path, receipt())
        assert.equal(denied.status(), 200)
        const failure = await denied.text()
        assert.match(failure, /event:\s*error/)
        assert.doesNotMatch(failure, /수신 확인됨|첫 응답|마지막 응답/)
        const reply = await api.post(path, receipt())
        assert.match(await reply.text(), /수신 확인됨/)
        assert.equal(reply.status(), 200)
      }
    },
  })
  const endedAt = performance.now()
  assert.equal(timeout.aborted, false, 'Client timeout is not server EOF')
  assert.equal(result, undefined)
  assert.ok(received)
  if (logout) {
    const elapsedMs = endedAt - logoutAt
    scenario.diagnostic('Logout request to EOF: ' + (endedAt - logoutStartedAt).toFixed(2)
      + ' ms, logout response to EOF: ' + elapsedMs.toFixed(2) + ' ms')
    assert.ok(elapsedMs <= 5000, 'Server did not close chat within five seconds of logout')
    assert.equal(events, beforeLogout)
    assert.deepEqual([...events.matchAll(/^event:\s*(\w+)/gm)].map(match => match[1]), ['started', 'message_delta'])
    assert.equal((await api.get('/api/auth/me')).status(), 401)
    return
  }
  assert.match(events, /첫 응답.*마지막 응답.*event:\s*completed/s)
}

test('native fetch reads the first chat delta and reaches server EOF within five seconds of logout', {
  skip: !browserUrl, timeout: 120000,
}, async t => {
  const browser = await requireDisposableApp({ nativeEvents: true })
  t.after(() => browser.close())
  const owner = await browser.newPage()
  await loginFixture(owner)
  const api = testApi(owner)
  const app = applicationFor(owner)
  const path = '/api/documents/chat'
  const cookies = await owner.context().cookies(browserUrl + path)
  assert.ok(cookies.length)
  const requestId = randomUUID()
  const body = Buffer.from(JSON.stringify({
    message: '점진 수신', documentType: 'RESUME', content: { schemaVersion: 1, pages: [] },
    sessionId: randomUUID(), requestId, context: { sourceIds: [], testRequestId: requestId }, history: [],
  }))
  const routePath = '/' + randomUUID()
  const controller = new AbortController()
  let host
  let accepted = false
  let serverEndedAt
  // Only an empty same-origin POST can trigger the fixed Node-owned request.
  const server = createServer(async (req, res) => {
    const headers = req.headers
    if (accepted || !host || req.socket.remoteAddress !== '127.0.0.1'
      || req.method !== 'POST' || req.url !== routePath || headers.host !== host
      || headers.origin !== 'http://' + host || headers['sec-fetch-site'] !== 'same-origin'
      || headers.accept !== 'text/event-stream' || headers['content-length'] !== '0'
      || ['transfer-encoding', 'cookie', 'authorization', 'proxy-authorization', 'x-catchup-test-token']
        .some(name => Object.hasOwn(headers, name))) {
      res.writeHead(403, { Connection: 'close' }).end()
      return
    }
    accepted = true
    server.close()
    res.on('close', () => {
      if (!res.writableFinished) controller.abort()
    })
    try {
      const result = await app.send('POST', path, {
        origin: app.origin, accept: 'text/event-stream', 'x-catchup-request': '1',
        cookie: cookies.map(item => item.name + '=' + item.value).join('; '),
        'content-type': 'application/json', 'content-length': body.length,
      }, body, {
        signal: controller.signal,
        onChunk(chunk) {
          if (!res.headersSent) res.writeHead(200, {
            'Content-Type': 'text/event-stream', 'Cache-Control': 'no-store', Connection: 'close',
          })
          res.write(chunk)
        },
      })
      if (controller.signal.aborted || app.signal.aborted || result !== undefined || !res.headersSent) {
        res.destroy()
        return
      }
      serverEndedAt = performance.now()
      res.end()
    } catch {
      res.destroy()
    }
  })
  t.after(() => {
    controller.abort()
    server.close()
    server.closeAllConnections()
  })
  server.listen(0, '127.0.0.1')
  await once(server, 'listening')
  assert.ok(server.address().port >= 49152)
  host = '127.0.0.1:' + server.address().port
  const origin = 'http://' + host
  const context = await owner.context().browser().newContext({ serviceWorkers: 'block' })
  t.after(() => context.close())
  await context.routeWebSocket(/.*/, socket => socket.close())
  let forwarded = false
  await context.route('**/*', route => {
    const request = route.request()
    if (request.method() === 'GET' && request.url() === origin + '/' && request.isNavigationRequest()) {
      return route.fulfill({ contentType: 'text/html', body: '<!doctype html><title>Chat</title>',
        headers: { 'Content-Security-Policy': "default-src 'none'; connect-src 'self'" } })
    }
    if (!forwarded && request.method() === 'POST' && request.resourceType() === 'fetch'
      && request.url() === origin + routePath && !request.postDataBuffer()?.length) {
      forwarded = true
      return route.continue()
    }
    return route.abort()
  })
  const page = await context.newPage()
  page.setDefaultTimeout(15000)
  await page.goto(origin + '/')
  assert.equal((await context.cookies()).length, 0)
  await page.evaluate(url => {
    if (!fetch.toString().includes('[native code]')) throw new Error('Expected native fetch')
    window.events = ''
    window.readChat = (async () => {
      const response = await fetch(url, {
        method: 'POST', credentials: 'omit', mode: 'same-origin', redirect: 'error',
        headers: { Accept: 'text/event-stream' },
      })
      if (response.status !== 200 || response.headers.get('content-type') !== 'text/event-stream') {
        throw new Error('Unexpected relay response')
      }
      const reader = response.body.getReader()
      const decoder = new TextDecoder('utf-8', { fatal: true })
      try {
        while (true) {
          const { done, value } = await reader.read()
          window.events += decoder.decode(value, { stream: !done })
          if (done) {
            window.eof = true
            return
          }
        }
      } finally {
        reader.releaseLock()
      }
    })().catch(() => { window.failed = true })
  }, routePath)
  await page.waitForFunction(() => window.failed || window.eof || /첫 응답[^\n]*\r?\n\r?\n/.test(window.events))
  const beforeLogout = await page.evaluate(() => {
    if (window.failed || window.eof) throw new Error('Chat ended before logout')
    return window.events
  })
  assert.deepEqual([...beforeLogout.matchAll(/^event:\s*(\w+)/gm)].map(match => match[1]),
    ['started', 'message_delta'])
  assert.doesNotMatch(beforeLogout, /마지막 응답/)
  assert.equal(serverEndedAt, undefined)
  const startedAt = performance.now()
  const logout = await api.post('/api/auth/logout')
  const logoutAt = performance.now()
  assert.equal(logout.status(), 200)
  await page.waitForFunction(() => window.eof || window.failed, null, { timeout: 6000, polling: 10 })
  const observedAt = performance.now()
  assert.equal(await page.evaluate(() => window.eof === true && !window.failed), true)
  assert.ok(serverEndedAt >= startedAt && serverEndedAt <= observedAt)
  t.diagnostic('Logout request to server EOF: ' + (serverEndedAt - startedAt).toFixed(2)
    + ' ms, logout response to server EOF: ' + (serverEndedAt - logoutAt).toFixed(2)
    + ' ms, logout request to observed browser EOF: ' + (observedAt - startedAt).toFixed(2)
    + ' ms, logout response to observed browser EOF: ' + (observedAt - logoutAt).toFixed(2) + ' ms')
  assert.ok(observedAt - startedAt <= 5000, 'Browser did not observe EOF within five seconds of logout request')
  assert.ok(observedAt - logoutAt <= 5000, 'Browser did not observe EOF within five seconds of logout')
  assert.equal(await page.evaluate(() => window.events), beforeLogout)
  assert.equal(controller.signal.aborted, false)
  assert.equal(server.listening, false)
  assert.equal((await context.cookies()).length, 0)
  assert.equal((await api.get('/api/auth/me')).status(), 401)
})

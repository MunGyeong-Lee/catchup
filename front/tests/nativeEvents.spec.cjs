const assert = require('node:assert/strict')
const { randomUUID } = require('node:crypto')
const { once } = require('node:events')
const { createServer } = require('node:http')
const { test } = require('node:test')
const { browserUrl, requireDisposableApp } = require('./browserGuard.cjs')
const { applicationFor } = require('./browserProxy.cjs')
const { loginFixture, testApi } = require('./account.cjs')

// A separate, cookie-free Chromium context may perform exactly one native GET.
// The relay owns the ephemeral listener and never accepts a destination or credentials from HTTP.
async function subscribe(t, sessionPage) {
  const app = applicationFor(sessionPage)
  const path = '/api/generation-jobs/events'
  const cookies = await sessionPage.context().cookies(browserUrl + path)
  assert.ok(cookies.length)
  const cookie = cookies.map(item => item.name + '=' + item.value).join('; ')
  const routePath = '/' + randomUUID()
  const controller = new AbortController()
  let accepted = false
  let ended = false
  let host
  const server = createServer(async (req, res) => {
    if (accepted || req.socket.remoteAddress !== '127.0.0.1' || req.method !== 'GET'
      || req.headers.host !== host || req.url !== routePath || req.headers.cookie
      || req.headers.accept !== 'text/event-stream' || req.headers['sec-fetch-site'] !== 'same-origin') {
      res.writeHead(403).end()
      return
    }
    accepted = true
    server.close()
    res.on('close', () => controller.abort())
    try {
      await app.send('GET', path, { accept: 'text/event-stream', origin: app.origin, cookie }, null, {
        signal: controller.signal, raw: true,
        onChunk(chunk) {
          if (!res.headersSent) res.writeHead(200, {
            'Content-Type': 'text/event-stream', 'Cache-Control': 'no-store', Connection: 'close',
          })
          res.write(chunk)
        },
      })
      ended = !controller.signal.aborted && res.headersSent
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
  const context = await sessionPage.context().browser().newContext({ serviceWorkers: 'block' })
  t.after(() => context.close())
  await context.routeWebSocket(/.*/, socket => socket.close())
  let forwarded = false
  await context.route('**/*', route => {
    const request = route.request()
    if (request.method() !== 'GET') return route.abort()
    if (request.url() === origin + '/' && request.isNavigationRequest()) {
      return route.fulfill({ contentType: 'text/html', body: '<!doctype html><title>Native SSE</title>',
        headers: { 'Content-Security-Policy': "default-src 'none'; connect-src 'self'" } })
    }
    if (!forwarded && request.url() === origin + routePath && request.resourceType() === 'eventsource') {
      forwarded = true
      return route.fallback()
    }
    return route.abort()
  })
  const page = await context.newPage()
  page.setDefaultTimeout(8000)
  await page.goto(origin + '/')
  await page.evaluate(url => {
    if (!EventSource.toString().includes('[native code]')) throw new Error('Expected native EventSource')
    window.events = []
    const stream = new EventSource(url)
    for (const type of ['ready', 'job']) stream.addEventListener(type, event => {
      window.events.push({ type, id: event.lastEventId, data: JSON.parse(event.data) })
    })
    stream.onerror = () => {
      stream.close()
      window.closedStream = true
    }
  }, routePath)
  await page.waitForFunction(() => window.events[0]?.type === 'ready')
  return {
    async job() {
      await page.waitForFunction(() => window.events.some(event => event.type === 'job'))
      return page.evaluate(() => window.events.find(event => event.type === 'job'))
    },
    async finish() {
      assert.equal((await testApi(sessionPage).post('/api/auth/logout')).status(), 200)
      await page.waitForFunction(() => window.closedStream)
      assert.ok(ended)
      assert.equal(server.listening, false)
      return page.evaluate(() => window.events.map(event => event.type))
    },
  }
}

test('native EventSource delivers committed job changes only to the owner and ends on logout', {
  skip: !browserUrl, timeout: 120000,
}, async t => {
  const browser = await requireDisposableApp({ nativeEvents: true })
  t.after(() => browser.close())
  const owner = await browser.newPage()
  const other = await browser.newPage()
  await loginFixture(owner)
  await loginFixture(other)
  const first = await subscribe(t, owner)
  const second = await subscribe(t, other)
  const result = await testApi(owner).post('/api/test/generation-event')
  assert.equal(result.status(), 200)
  const { response } = await result.json()
  const job = await first.job()
  assert.match(response.job_id, /^[a-f0-9-]{36}$/)
  assert.ok(Number.isSafeInteger(response.event_id))
  assert.equal(job.id, String(response.event_id))
  assert.equal(job.data.event_id, response.event_id)
  assert.equal(job.data.job_id, response.job_id)
  assert.equal(response.status, 'SUCCEEDED')
  assert.equal(response.application_status, 'EDIT_CONFLICT')
  assert.equal(job.data.status, response.status)
  assert.equal(job.data.application_status, response.application_status)
  assert.deepEqual(await first.finish(), ['ready', 'job'])
  assert.deepEqual(await second.finish(), ['ready'])
})

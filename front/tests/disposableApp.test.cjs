const assert = require('node:assert/strict')
const { createHmac, randomBytes } = require('node:crypto')
const childProcess = require('node:child_process')
const { once } = require('node:events')
const { createServer } = require('node:http')
const { createConnection } = require('node:net')
const { test } = require('node:test')

// Only the Gradle subprocess is replaced. The Unix control socket, peer check,
// HTTP transport and loopback listener are real and created by this test.
async function fixture(t, scenario) {
  const token = randomBytes(32).toString('hex')
  const seen = []
  const server = createServer((req, res) => {
    const challenge = req.headers['x-catchup-test-challenge']
    seen.push({ path: req.url, socket: req.socket, authenticated: req.headers['x-catchup-test-token'] === token })
    if (req.url === '/__catchup_test_identity') {
      const proof = createHmac('sha256', token).update(challenge).digest('hex')
      res.writeHead(204, { 'x-catchup-test-proof': scenario === 'wrong' ? '0'.repeat(64) : proof,
        connection: scenario === 'drop' ? 'close' : 'keep-alive' })
    } else if (scenario === 'finite') {
      res.writeHead(200, { 'content-type': 'text/event-stream' })
      res.write('event:started\n\n')
      setTimeout(() => res.end('event:completed\n\n'), 100)
      return
    } else if (scenario === 'limit') {
      res.writeHead(200, { 'content-type': 'text/event-stream' })
      return res.end(Buffer.alloc(1024 * 1024 + Number(req.headers['x-over'])))
    } else if (scenario === 'redirect') {
      res.writeHead(307, { location: '/api/redirected' })
    } else {
      res.writeHead(200)
    }
    res.end()
  })
  server.listen(0, '127.0.0.1')
  await once(server, 'listening')
  t.after(() => server.close())
  const port = server.address().port
  assert.ok(port >= 49152)
  const original = childProcess.spawn
  let child
  const mock = t.mock.method(childProcess, 'spawn', (program, args, options) => {
    if (program !== './gradlew') return original(program, args, options)
    const path = options.env.CATCHUP_TEST_SOCKET
    const line = JSON.stringify({ port, token }) + '\n'
    child = original(process.execPath, ['-e', `
      const socket = require('node:net').connect(process.env.CATCHUP_TEST_SOCKET)
      process.stdin.pipe(socket)
      socket.once("close", () => process.exit(0))
    `], { env: { CATCHUP_TEST_SOCKET: path }, stdio: ['pipe', 'ignore', 'ignore'] })
    if (scenario === 'outsider') {
      const outsider = createConnection(path)
      outsider.on('error', () => {})
      outsider.write(line)
    } else child.stdin.write(line)
    return child
  })
  delete require.cache[require.resolve('./disposableApp.cjs')]
  const { startDisposableApp } = require('./disposableApp.cjs')
  t.after(() => { mock.mock.restore(); child?.kill() })
  if (scenario === 'outsider') {
    await assert.rejects(startDisposableApp(), /unavailable/)
    assert.equal(seen.length, 0)
    return
  }
  const app = await startDisposableApp()
  t.after(() => app.close())
  const send = () => app.send('POST', '/api/fixture', {}, Buffer.from('test'))
  return { app, send, seen, child, server, port }
}

test('an unrelated first Unix peer cannot nominate a server even with a well-formed message', async t => {
  await fixture(t, 'outsider')
})

for (const scenario of ['wrong', 'drop', 'redirect']) {
  test('no retry or redirect after ' + scenario, async t => {
    const { app, send, seen } = await fixture(t, scenario)
    await assert.rejects(send(), /unavailable/)
    assert.ok(app.signal.aborted)
    assert.equal(seen[0].authenticated, false)
    assert.equal(seen.length, scenario === 'redirect' ? 2 : 1)
    if (scenario === 'redirect') {
      assert.ok(seen[1].authenticated)
      assert.ok(seen[0].socket === seen[1].socket)
    }
  })
}

test('closing the channel disables even previously verified destinations', async t => {
  const { app, child, send, seen } = await fixture(t, 'disconnect')
  assert.equal((await send()).status, 200)
  const stopped = once(app.signal, 'abort')
  child.stdin.end()
  await stopped
  await assert.rejects(send(), /unavailable/)
  assert.equal(seen.length, 2)
})

test('a new listener reusing the same port receives no credentials or application request', async t => {
  const { server, port, send } = await fixture(t, 'reuse')
  assert.equal((await send()).status, 200)
  await new Promise(resolve => server.close(resolve))
  const paths = []
  const replacement = createServer((req, res) => {
    paths.push([req.url, !!req.headers['x-catchup-test-token']])
    res.writeHead(204).end()
  })
  replacement.listen(port, '127.0.0.1')
  await once(replacement, 'listening')
  t.after(() => replacement.close())
  await assert.rejects(send(), /unavailable/)
  assert.deepEqual(paths, [['/__catchup_test_identity', false]])
})

test('startup timeout closes the control socket and stops the launcher', async t => {
  const original = childProcess.spawn
  const { existsSync } = require('node:fs')
  let child
  let socketPath
  let started
  const listening = new Promise(resolve => { started = resolve })
  t.mock.method(childProcess, 'spawn', (program, args, options) => {
    assert.equal(program, './gradlew')
    socketPath = options.env.CATCHUP_TEST_SOCKET
    child = original(process.execPath, ['-e', 'process.stdin.resume()'], { env: {}, stdio: ['pipe', 'ignore', 'ignore'] })
    started()
    return child
  })
  delete require.cache[require.resolve('./disposableApp.cjs')]
  const { startDisposableApp } = require('./disposableApp.cjs')
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const rejected = assert.rejects(startDisposableApp(), /unavailable/)
  await listening
  const exited = once(child, 'exit')
  t.mock.timers.tick(60000)
  await rejected
  await exited
  assert.equal(existsSync(socketPath), false)
  assert.equal(child.signalCode, 'SIGTERM')
})

test('document POST buffers the complete SSE response', async t => {
  const { app } = await fixture(t, 'finite')
  const result = await app.send('POST', '/api/documents/chat', {}, null)
  assert.equal(result.body.toString(), 'event:started\n\nevent:completed\n\n')
})

for (const [method, path] of [['POST', '/api/documents/chat?extra=1'], ['GET', '/api/documents/chat']]) {
  test('reject unexpected SSE on ' + method + ' ' + path, async t => {
    const { app } = await fixture(t, 'finite')
    await assert.rejects(app.send(method, path, {}, null), /unavailable/)
    assert.ok(app.signal.aborted)
  })
}

test('buffered document chat accepts exactly 1 MiB and closes on overflow', async t => {
  const { app } = await fixture(t, 'limit')
  const send = over => app.send('POST', '/api/documents/chat', { 'x-over': over }, null)
  assert.equal((await send(0)).body.length, 1024 * 1024)
  await assert.rejects(send(1), /unavailable/)
  assert.ok(app.signal.aborted)
})

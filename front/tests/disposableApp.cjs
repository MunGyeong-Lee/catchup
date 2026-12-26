const { spawn } = require('node:child_process')
const { createHmac, randomBytes, timingSafeEqual } = require('node:crypto')
const { once } = require('node:events')
const { chmodSync, mkdtempSync, readFileSync, rmSync } = require('node:fs')
const { Agent, request } = require('node:http')
const { createServer, createConnection } = require('node:net')
const { join } = require('node:path')

const host = '127.0.0.1'
const backend = join(__dirname, '../../back')
const unavailable = () => new Error('Disposable backend unavailable or identity verification failed')

function parseHandshake(line) {
  if (!/^\{"port":\d{5},"token":"[a-f0-9]{64}"\}\n$/.test(line)) throw unavailable()
  const { port, token } = JSON.parse(line)
  if (port < 49152 || port > 65535) throw unavailable()
  return { port, token }
}

// No pool is shared across requests. A second dial, including a transparent replacement
// after the challenge, must fail before Node can write headers or a body.
async function exchange(session, method, path, headers, body, stream) {
  const { port, token } = session
  const signal = stream ? AbortSignal.any([session.signal, stream.signal]) : session.signal
  if (stream?.signal.aborted) return
  if (signal.aborted || !path.startsWith('/api/')) throw unavailable()
  const agent = new Agent({ keepAlive: true, maxSockets: 1 })
  let socket
  agent.createConnection = (_options, callback) => {
    if (socket || signal.aborted) {
      callback(unavailable())
      return
    }
    socket = createConnection({ host, port, signal })
    return socket
  }
  function send(method, path, headers, body) {
    return new Promise((resolve, reject) => {
      const outgoing = request({ host, port, method, path, headers, agent, signal }, resolve)
      outgoing.on('error', reject)
      outgoing.setTimeout(30000, () => outgoing.destroy(unavailable()))
      outgoing.end(body)
    })
  }
  try {
    const challenge = randomBytes(32).toString('hex')
    const identity = await send('GET', '/__catchup_test_identity', { 'x-catchup-test-challenge': challenge })
    const proof = identity.headers['x-catchup-test-proof']
    const expected = createHmac('sha256', token).update(challenge).digest()
    if (identity.statusCode !== 204 || !/^[a-f0-9]{64}$/.test(proof)
      || !timingSafeEqual(expected, Buffer.from(proof, 'hex'))) throw unavailable()
    if (!identity.readableEnded) {
      const finished = once(identity, 'end')
      identity.resume()
      await finished
    }
    if (signal.aborted || socket.destroyed || !socket.writable) throw unavailable()
    const response = await send(method, path, {
      ...headers, connection: 'close', 'x-catchup-test-token': token,
    }, body)
    if (response.statusCode >= 300 && response.statusCode < 400) throw unavailable()
    const documentChat = method === 'POST' && path === '/api/documents/chat'
    const events = response.headers['content-type']?.startsWith('text/event-stream')
    if (events && !documentChat) throw unavailable()
    if (stream && response.statusCode === 200 && events) {
      response.setEncoding('utf8')
      for await (const text of response) await stream.onChunk(text)
      return
    }
    // Buffered chat needs its terminal event to commit or roll back the edit.
    const chunks = []
    let bytes = 0
    for await (const chunk of response) {
      bytes += chunk.length
      if (documentChat && bytes > 1024 * 1024) throw unavailable()
      chunks.push(chunk)
    }
    return { status: response.statusCode, headers: response.headers, body: Buffer.concat(chunks) }
  } catch {
    if (stream?.signal.aborted) return
    throw unavailable()
  } finally {
    agent.destroy()
    socket?.destroy()
  }
}

// macOS LOCAL_PEERPID identifies the process that connected, even if another
// process of the same user discovered the private socket before Gradle was ready.
async function isLauncherDescendant(connection, launcherPid) {
  if (process.platform !== 'darwin' || !launcherPid) return false
  const check = spawn('/usr/bin/python3', ['-I', '-c', `
import socket, subprocess, sys
peer = socket.socket(fileno=3)
pid = peer.getsockopt(0, 2)
for _ in range(12):
    if pid <= 1:
        break
    if pid == int(sys.argv[1]):
        sys.exit(0)
    pid = int(subprocess.check_output(['/bin/ps', '-p', str(pid), '-o', 'ppid=']))
sys.exit(1)
`, String(launcherPid)], {
    env: { PATH: '/usr/bin:/bin' }, stdio: ['ignore', 'ignore', 'ignore', connection], timeout: 3000,
  })
  const [code] = await once(check, 'exit')
  return code === 0
}

async function startDisposableApp() {
  // Do not run an older checkout's unguarded bootTestRun.
  if (process.env.NODE_DEBUG || process.env.NODE_DEBUG_NATIVE) throw unavailable()
  const build = readFileSync(join(backend, 'build.gradle'), 'utf8')
  if (!['CATCHUP_TEST_SOCKET', 'isolated.yml', 'bootTestRun', 'com.moon.catchup.support.IsolatedBrowserApplication'].every(key => build.includes(key))) throw unavailable()
  const directory = mkdtempSync('/tmp/catchup-browser-')
  chmodSync(directory, 0o700)
  const socketPath = join(directory, 'app.sock')
  const server = createServer()
  const controller = new AbortController()
  const { signal } = controller
  let child
  let peer
  let authenticatedPeer = false
  let timer
  function close() {
    if (signal.aborted) return
    controller.abort()
    clearTimeout(timer)
    peer?.destroy()
    server.close()
    // A connected JVM exits on control EOF. Allow Gradle's cleanup finalizer to run.
    if (child && child.exitCode === null && !child.signalCode) {
      if (!authenticatedPeer) child.kill()
      else {
        const deadline = setTimeout(() => child.kill(), 15000).unref()
        child.once('exit', () => clearTimeout(deadline))
      }
    }
    rmSync(directory, { recursive: true, force: true })
    process.off('exit', close)
  }
  process.once('exit', close)
  try {
    server.listen(socketPath)
    await once(server, 'listening')
    return await new Promise((resolve, reject) => {
      const fail = () => {
        close()
        reject(unavailable())
      }
      timer = setTimeout(fail, 60000)
      server.on('error', fail)
      server.on('connection', async connection => {
        if (peer || signal.aborted) return connection.destroy()
        peer = connection
        server.close()
        peer.on('error', fail).on('close', fail).on('end', fail)
        if (!await isLauncherDescendant(peer, child?.pid).catch(() => false) || signal.aborted) return fail()
        // Passing the socket to the peer checker pauses Node's readable stream.
        peer.resume()
        let line = ''
        peer.on('data', chunk => {
          if (line.includes('\n') || chunk.length + line.length > 128) return fail()
          line += chunk.toString('latin1')
          if (!line.includes('\n')) return
          try {
            const session = { ...parseHandshake(line), signal }
            authenticatedPeer = true
            clearTimeout(timer)
            resolve({
              close, signal, origin: 'http://' + host + ':' + session.port,
              async send(...args) {
                try {
                  return await exchange(session, ...args)
                } catch {
                  close()
                  throw unavailable()
                }
              },
            })
          } catch {
            fail()
          }
        })
      })
      const env = { CATCHUP_TEST_SOCKET: socketPath }
      for (const key of ['PATH', 'HOME', 'TMPDIR', 'LANG', 'LC_ALL', 'JAVA_HOME']) {
        if (process.env[key]) env[key] = process.env[key]
      }
      child = spawn('./gradlew', ['--no-daemon', 'bootTestRun'], { cwd: backend, env, stdio: 'ignore' })
      child.once('error', fail).once('exit', fail)
    })
  } catch {
    close()
    throw unavailable()
  }
}

module.exports = { parseHandshake, startDisposableApp }

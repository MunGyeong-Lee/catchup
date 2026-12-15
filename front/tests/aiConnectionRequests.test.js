import assert from 'node:assert/strict'
import { setImmediate } from 'node:timers/promises'
import test from 'node:test'
import { observeAiConnection } from '../src/aiConnectionRequests.js'

const connectionPath = '/api/ai/connection'
const initial = { connectionStatus: 'NOT_REGISTERED', operationStatus: 'IDLE', generationAvailable: false }
const signingIn = { ...initial, operationStatus: 'SIGNING_IN' }
const ready = { connectionStatus: 'READY', operationStatus: 'SUCCEEDED', generationAvailable: true }
const revoked = { connectionStatus: 'REVOKED', operationStatus: 'SUCCEEDED', generationAvailable: false }

function statusResponse(response, status = 200) {
  return Response.json({ error: null, response }, { status })
}

function observe(t, request) {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const fetch = t.mock.method(globalThis, 'fetch', request)
  const updates = []
  const observer = observeAiConnection(view => updates.push(view))
  t.after(observer.stop)
  return { fetch, updates, observer }
}

test('reads once on entry and serializes sign-in, polling, reauthentication and disconnect', async t => {
  let resolvePoll
  const replies = [
    () => statusResponse(initial),
    () => statusResponse(signingIn, 202),
    () => new Promise(resolve => { resolvePoll = resolve }),
    () => statusResponse(ready),
    () => statusResponse({ ...ready, operationStatus: 'SIGNING_IN' }, 202),
    () => statusResponse({ ...ready, operationStatus: 'CANCELED' }),
    () => statusResponse(revoked),
  ]
  const { fetch, updates, observer } = observe(t, () => replies.shift()())
  t.mock.timers.tick(1)
  await setImmediate()
  t.mock.timers.tick(10000)
  assert.equal(fetch.mock.callCount(), 1)

  await Promise.all([observer.run('connect'), observer.run('connect')])
  assert.deepEqual(updates.at(-1).status, signingIn)
  t.mock.timers.tick(2000)
  await observer.run('status')
  await observer.run('disconnect')
  t.mock.timers.tick(10000)
  assert.equal(fetch.mock.callCount(), 3)

  resolvePoll(statusResponse(signingIn))
  await setImmediate()
  t.mock.timers.tick(2000)
  await setImmediate()
  assert.deepEqual(updates.at(-1).status, ready)
  await observer.run('reauthenticate')
  t.mock.timers.tick(2000)
  await setImmediate()
  assert.deepEqual(updates.at(-1).status, { ...ready, operationStatus: 'CANCELED' })
  await observer.run('disconnect')
  t.mock.timers.tick(10000)
  assert.deepEqual(updates.at(-1).status, revoked)

  assert.deepEqual(fetch.mock.calls.map(({ arguments: [path, options] }) => {
    assert.equal(options.cache, 'no-store')
    assert.equal(options.body, undefined)
    assert.deepEqual(options.headers, options.method === 'GET' ? undefined : { 'X-Catchup-Request': '1' })
    return [options.method, path]
  }), [
    ['GET', connectionPath], ['POST', connectionPath], ['GET', connectionPath], ['GET', connectionPath],
    ['POST', `${connectionPath}/reauthentication`], ['GET', connectionPath], ['DELETE', connectionPath],
  ])
})

test('observes shared work on 409, pauses on read failure and checks again without replaying the mutation', async t => {
  const disconnecting = { ...revoked, connectionStatus: 'REVOCATION_UNCONFIRMED', operationStatus: 'DISCONNECTING' }
  const replies = [
    statusResponse(initial),
    Response.json({ error: 'AI_CONNECTION_BUSY' }, { status: 409 }),
    statusResponse(disconnecting),
    Response.json({ error: 'AI_CONNECTION_UNAVAILABLE' }, { status: 503 }),
    statusResponse(revoked),
  ]
  const { fetch, updates, observer } = observe(t, () => replies.shift())
  t.mock.timers.tick(1)
  await setImmediate()
  await observer.run('connect')
  assert.deepEqual(updates.at(-1).status, disconnecting)
  t.mock.timers.tick(2000)
  await setImmediate()
  assert.equal(updates.at(-1).error, 'status')
  t.mock.timers.tick(10000)
  assert.equal(fetch.mock.callCount(), 4)
  await observer.run('status')
  assert.deepEqual(updates.at(-1).status, revoked)
  assert.deepEqual(fetch.mock.calls.map(call => call.arguments[1].method), ['GET', 'POST', 'GET', 'GET', 'GET'])
})

test('stopping aborts in-flight polling and ignores a late response', async t => {
  let resolvePoll
  const { fetch, updates, observer } = observe(t, () => statusResponse(signingIn))
  t.mock.timers.tick(1)
  await setImmediate()
  // Replace the next request with one that finishes after the panel unmounts.
  fetch.mock.mockImplementationOnce(() => new Promise(resolve => { resolvePoll = resolve }), 1)
  t.mock.timers.tick(2000)
  const updatesBeforeStop = updates.length
  observer.stop()
  assert.equal(fetch.mock.calls[1].arguments[1].signal.aborted, true)
  resolvePoll(statusResponse(signingIn))
  await setImmediate()
  t.mock.timers.tick(10000)
  assert.equal(updates.length, updatesBeforeStop)
  assert.equal(fetch.mock.callCount(), 2)
})

test('cancels only the displayed sign-in and allows immediate reauthentication', async t => {
  const attempt = {
    ...ready, operationStatus: 'SIGNING_IN', signInId: '510a4623-86d5-4841-a714-169c512048aa',
    signInExpiresAt: Date.now() + 300000,
  }
  const replies = [
    statusResponse(attempt),
    statusResponse({ ...ready, operationStatus: 'CANCELED' }),
    statusResponse(attempt, 202),
  ]
  const { fetch, observer, updates } = observe(t, () => replies.shift())
  t.mock.timers.tick(1)
  await setImmediate()
  assert.deepEqual(updates.at(-1).status, attempt)
  await observer.run('cancel', 'stale')
  await observer.run('disconnect')
  assert.equal(fetch.mock.callCount(), 1)
  await observer.run('cancel', attempt.signInId)
  const [path, options] = fetch.mock.calls[1].arguments
  assert.equal(path, `${connectionPath}/sign-ins/${attempt.signInId}`)
  assert.equal(options.method, 'DELETE')
  assert.deepEqual(options.headers, { 'X-Catchup-Request': '1' })
  assert.equal(updates.at(-1).status.operationStatus, 'CANCELED')
  t.mock.timers.tick(3000)
  assert.equal(fetch.mock.callCount(), 2)
  await observer.run('reauthenticate')
  assert.equal(fetch.mock.calls[2].arguments[0], `${connectionPath}/reauthentication`)
})

test('distinguishes a rejected local origin from a status lookup failure', async t => {
  const { updates } = observe(t, () => Response.json({ error: 'AI_CONNECTION_FORBIDDEN' }, { status: 403 }))
  t.mock.timers.tick(1)
  await setImmediate()
  assert.equal(updates.at(-1).error, 'forbidden')
})

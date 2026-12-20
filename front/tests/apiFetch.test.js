import assert from 'node:assert/strict'
import { test } from 'node:test'
import { apiFetch, observeSession, requestAccount, requestSessionCheck, resetSessionRevision } from '../src/apiFetch.js'

test('adds the write header for JSON and multipart without overriding the browser boundary', async t => {
  const fetch = t.mock.method(globalThis, 'fetch', async () => Response.json({}))
  for (const method of ['POST', 'PUT', 'PATCH', 'DELETE']) {
    const body = new FormData()
    await apiFetch('/api/sources', { method, body })
    assert.deepEqual(fetch.mock.calls.at(-1).arguments[1], { method, body, headers: { 'X-Catchup-Request': '1' } })
  }
  await apiFetch('/api/sources', { method: 'POST', headers: { 'Content-Type': 'application/json' } })
  assert.deepEqual(fetch.mock.calls.at(-1).arguments[1].headers,
    { 'X-Catchup-Request': '1', 'Content-Type': 'application/json' })
  await apiFetch('/api/sources')
  assert.equal(fetch.mock.calls.at(-1).arguments[1].headers, undefined)
  await assert.rejects(apiFetch('https://example.test/api/sources', { method: 'POST' }))
  assert.equal(fetch.mock.calls.length, 6)
})

test('ignores stale failures and invalid credentials while expiring the current session on a protected 401', async t => {
  const stale = Promise.withResolvers()
  const events = []
  const unauthorized = () => Response.json({ error: 'INVALID_CREDENTIALS' }, { status: 401 })
  t.after(observeSession(() => events.push('expired'), () => events.push('check')))
  t.mock.method(globalThis, 'fetch', async path => path.endsWith('/stale') ? stale.promise : unauthorized())
  const oldRequest = apiFetch('/api/stale')
  resetSessionRevision()
  stale.resolve(unauthorized())
  await assert.rejects(oldRequest, { name: 'AbortError' })
  assert.equal(await requestAccount('me'), null)
  assert.equal(await requestAccount('logout'), null)
  await assert.rejects(requestAccount('login', { email: 'invalid@example.test', password: 'test' }),
    { code: 'INVALID_CREDENTIALS' })
  assert.deepEqual(events, [])
  requestSessionCheck()
  await apiFetch('/api/sources')
  assert.deepEqual(events, ['check', 'expired'])
})

test('account login requires a usable expiry and logout sends no body', async t => {
  const account = { user_id: 2, email: 'test@example.test' }
  const fetch = t.mock.method(globalThis, 'fetch', async () => Response.json({ error: null, response: account }))
  await assert.rejects(requestAccount('login'), /Invalid account response/)
  account.expires_at = '2030-01-01T12:00:00Z'
  assert.deepEqual(await requestAccount('me'), account)
  fetch.mock.mockImplementation(async () => Response.json({ error: null, response: null }))
  assert.equal(await requestAccount('logout'), null)
  const options = fetch.mock.calls.at(-1).arguments[1]
  assert.equal(options.body, undefined)
  assert.equal(options.headers['X-Catchup-Request'], '1')
})

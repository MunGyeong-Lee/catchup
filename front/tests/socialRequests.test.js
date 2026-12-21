import assert from 'node:assert/strict'
import { test } from 'node:test'
import { finishSocial, readSocialCallback, startSocial, unlinkSocial } from '../src/socialRequests.js'

test('OAuth return clears the URL before exchange, rejects duplicates and never forwards extra parameters', async t => {
  const cleared = []
  const callback = search => readSocialCallback({ pathname: '/oauth/google/callback', search },
    { replaceState: (...args) => cleared.push(args) })
  const fetch = t.mock.method(globalThis, 'fetch', async () => Response.json({ error: null,
    response: { user_id: 1, email: null, expires_at: '2030-01-01T12:00:00Z' } }))
  for (const query of ['code=c', 'state=a&state=b&code=c', 'state=a&code=c&error=e', 'state=a&code=x&code=y']) {
    await assert.rejects(finishSocial(callback(query)), /올바르지/)
  }
  assert.equal(fetch.mock.calls.length, 0)
  const pending = callback('code=c&state=a&scope=s&error_description=ignored')
  assert.deepEqual(cleared, Array(5).fill([null, '', '/']))
  assert.equal((await finishSocial(pending)).email, null)
  const [path, request] = fetch.mock.calls[0].arguments
  assert.equal(path, '/api/auth/social/google/callback')
  assert.deepEqual(JSON.parse(request.body), { code: 'c', state: 'a', error: null })
  assert.equal(request.headers['X-Catchup-Request'], '1')
})

test('only the selected provider can receive a browser redirect and social writes carry the request header', async t => {
  const fetch = t.mock.method(globalThis, 'fetch', async () => Response.json({ error: null,
    response: { authorization_url: 'https://accounts.google.com.evil.test/oauth' } }))
  await assert.rejects(startSocial('GOOGLE', 'login'), /소셜 인증/)
  await unlinkSocial('NAVER')
  for (const call of fetch.mock.calls) {
    const [, request] = call.arguments
    assert.equal(request.body, undefined)
    assert.equal(request.headers['X-Catchup-Request'], '1')
  }
  assert.equal(fetch.mock.calls[1].arguments[1].method, 'DELETE')
})

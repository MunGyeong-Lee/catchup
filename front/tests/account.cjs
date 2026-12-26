const { applicationFor, fixtureResponse } = require('./browserProxy.cjs')
const assert = require('node:assert/strict')
const { randomUUID } = require('node:crypto')

function testCredentials() {
  return { email: 'catchup-' + randomUUID() + '@example.test', password: randomUUID() }
}

// Set headers only on direct API fixtures. Browser interactions must exercise the real frontend headers.
function testApi(page) {
  applicationFor(page)
  const request = (path, options) => fixtureResponse(page, path, options)
  return {
    fetch: request,
    get: path => request(path),
    post: (path, options) => request(path, { ...options, method: 'POST' }),
    put: (path, options) => request(path, { ...options, method: 'PUT' }),
    delete: (path, options) => request(path, { ...options, method: 'DELETE' }),
  }
}

async function loginFixture(page, { connected = false } = {}) {
  const api = testApi(page)
  assert.equal(connected, false, 'Existing AI accounts are disabled')
  const data = testCredentials()
  assert.equal((await api.post('/api/auth/signup', { data })).status(), 201, 'Test signup failed')
  assert.equal((await api.post('/api/auth/login', { data })).status(), 200, 'Test login failed')
}

async function mockAccount(page) {
  await page.route('**/api/auth/me', route => route.fulfill({
    json: { error: null, response: { user_id: 1, email: 'test@example.test',
      expires_at: new Date(Date.now() + 3600000).toISOString() } },
  }))
}

module.exports = { loginFixture, mockAccount, testApi, testCredentials }

const assert = require('node:assert/strict')
const { randomUUID } = require('node:crypto')

function testCredentials() {
  return { email: 'catchup-' + randomUUID() + '@example.test', password: randomUUID() }
}

// Set headers only on direct API fixtures. Browser interactions must exercise the real frontend headers.
function testApi(page) {
  const origin = new URL(process.env.CATCHUP_BROWSER_URL).origin
  const request = (path, options) => {
    const url = new URL(path, origin)
    assert.equal(url.origin, origin)
    return page.request.fetch(url.href, {
      ...options,
      headers: { Origin: origin, 'Sec-Fetch-Site': 'same-origin', 'X-Catchup-Request': '1', ...options.headers },
    })
  }
  return {
    fetch: request,
    post: (path, options) => request(path, { ...options, method: 'POST' }),
    put: (path, options) => request(path, { ...options, method: 'PUT' }),
    delete: (path, options) => request(path, { ...options, method: 'DELETE' }),
  }
}

async function loginFixture(page, { connected = false } = {}) {
  const api = testApi(page)
  const data = connected
    ? { email: process.env.CATCHUP_E2E_EMAIL, password: process.env.CATCHUP_E2E_PASSWORD }
    : testCredentials()
  if (connected) {
    assert.ok(data.email && data.password, 'Configure the isolated ChatGPT-linked test account')
  } else {
    assert.equal((await api.post('/api/auth/signup', { data })).status(), 201, 'Test signup failed')
  }
  assert.equal((await api.post('/api/auth/login', { data })).status(), 200, 'Test login failed')
}

async function mockAccount(page) {
  await page.route('**/api/auth/me', route => route.fulfill({
    json: { error: null, response: { user_id: 1, email: 'test@example.test',
      expires_at: new Date(Date.now() + 3600000).toISOString() } },
  }))
}

module.exports = { loginFixture, mockAccount, testApi, testCredentials }

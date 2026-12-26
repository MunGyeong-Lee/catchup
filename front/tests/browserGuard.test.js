import assert from 'node:assert/strict'
import { test } from 'node:test'
import { checkBrowserEnvironment, staticFile } from './browserGuard.cjs'
import { parseHandshake } from './disposableApp.cjs'
import { apiUrl } from './browserProxy.cjs'
import { testApi } from './account.cjs'

test('rejects existing servers and credentials before loading a browser or sending requests', () => {
  for (const url of ['', 'http://localhost:5173', 'http://127.0.0.1:51234', 'https://example.test']) {
    assert.throws(() => checkBrowserEnvironment({ CATCHUP_BROWSER_URL: url }), /reject external/)
  }
  for (const key of ['CATCHUP_E2E_EMAIL', 'CATCHUP_E2E_PASSWORD', 'CATCHUP_E2E_USER_ID']) {
    assert.throws(() => checkBrowserEnvironment({ [key]: 'fixture' }), /existing accounts/)
  }
  assert.throws(() => checkBrowserEnvironment({ CATCHUP_TEST_SOCKET: '/tmp/existing' }), /reject external/)
  assert.throws(() => checkBrowserEnvironment({ CATCHUP_ACTIVITY_LIVE: '1' }), /forbidden/)
  assert.throws(() => checkBrowserEnvironment({ CATCHUP_BROWSER_MODE: 'integration' }), /require Playwright/)
  assert.equal(checkBrowserEnvironment({
    CATCHUP_BROWSER_MODE: 'integration', CATCHUP_PLAYWRIGHT_MODULE: 'test', CATCHUP_CHROMIUM: 'test',
  }), 'https://catchup.invalid')
  assert.throws(() => testApi({ get request() { return assert.fail('unexpected API access') } }), /disposable backend/)
})

test('offline routes serve only local application files on the synthetic origin', () => {
  const resolve = path => staticFile(new URL(path, 'https://catchup.invalid'))
  assert.equal(resolve('/'), 'index.html')
  assert.equal(resolve('/assets/index-Ab1.js'), 'assets/index-Ab1.js')
  assert.equal(resolve('/oauth/google/callback?code=example'), 'index.html')
  for (const file of ['assets/NotoSansKR-Regular-a8b.ttf', 'assets/NanumMyeongjo-Regular-b3d.ttf',
    'assets/NanumGothicCoding-Regular-9bD.ttf', 'assets/OFL-D0_8a.txt', 'fonts/noto-sans-kr/OFL.txt',
    'fonts/noto-sans-kr/NotoSansKR-Regular.woff2']) {
    assert.equal(resolve('/' + file), file)
  }
  for (const path of ['/assets/other.ttf', '/assets/secret.txt', '/fonts/other/OFL.txt', '//example.test/', 'http://catchup.invalid/', '/api/auth/signup', '/assets/../.env',
    '/assets/%2fsecret.js', '/assets/nested/index.js', 'https://user@catchup.invalid/']) {
    assert.equal(resolve(path), undefined)
  }
})

test('the browser channel accepts only one high-port handshake with a 256-bit token', () => {
  const token = 'ab'.repeat(32)
  const line = (port, value = token) => JSON.stringify({ port, token: value }) + '\n'
  for (const port of [49152, 65535]) assert.equal(parseHandshake(line(port)).port, port)
  for (const invalid of [line(5432), line(49151), line(65536), line('50000'), line(50000, token.slice(2)),
    line(50000, token.toUpperCase()), line(50000).trim(), line(50000) + line(50001)]) {
    assert.throws(() => parseHandshake(invalid), /identity verification failed/)
  }
})

test('browser and fixture requests reject external origins and paths before any connection', () => {
  assert.equal(apiUrl('/api/auth/me').pathname, '/api/auth/me')
  for (const path of ['//example.test/api/auth/me', 'http://127.0.0.1:50000/api/auth/me',
    'https://user@catchup.invalid/api/auth/me', '/api/../admin', '/api/%2Fexample.test', '/__catchup_test_identity']) {
    assert.throws(() => apiUrl(path), /same-origin/)
  }
})

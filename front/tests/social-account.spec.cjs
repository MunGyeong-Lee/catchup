const { launchMockBrowser, mockBrowserUrl } = require('./browserGuard.cjs')
const assert = require('node:assert/strict')
const { join } = require('node:path')
const { test } = require('node:test')

const { CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM, CATCHUP_EXPORT_ARTIFACTS } = process.env
const configured = mockBrowserUrl && CATCHUP_PLAYWRIGHT_MODULE && CATCHUP_CHROMIUM
const origins = { KAKAO: 'https://kauth.kakao.com', GOOGLE: 'https://accounts.google.com', NAVER: 'https://nid.naver.com' }

test('social login, link, unlink and rejection preserve the right session, including StrictMode', {
  skip: !configured, timeout: 45000,
}, async t => {
  const browser = await launchMockBrowser()
  t.after(() => browser.close())
  const page = await browser.newPage({ baseURL: mockBrowserUrl })
  page.setDefaultTimeout(6000)
  const button = name => page.getByRole('button', { name, exact: true })
  const screenshot = async name => {
    if (CATCHUP_EXPORT_ARTIFACTS) await page.screenshot({ path: join(CATCHUP_EXPORT_ARTIFACTS, name), fullPage: true })
  }
  const linked = new Set()
  const callbacks = []
  const errors = []
  const account = { user_id: 1, email: null, expires_at: new Date(Date.now() + 3600000).toISOString() }
  page.on('pageerror', error => errors.push(error.message))
  page.on('request', request => {
    if (/code=|state=/.test(request.headers().referer)) errors.push('callback query in referrer ' + new URL(request.url()).pathname)
  })
  await page.addInitScript(() => { window.EventSource = class extends EventTarget { close() {} } })
  await page.route('https://cdn.jsdelivr.net/**', route => route.abort())
  for (const [provider, origin] of Object.entries(origins)) {
    await page.route(origin + '/**', route => {
      const result = provider === 'NAVER' ? 'error=access_denied' : 'code=example'
      const location = new URL('/oauth/' + provider.toLowerCase() + '/callback?state=mock&' + result, mockBrowserUrl)
      return route.fulfill({ contentType: 'text/html', body: '<script>location.replace(' + JSON.stringify(location.href) + ')</script>' })
    })
  }
  await page.route('**/api/**', route => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    const success = response => route.fulfill({ json: { error: null, response } })
    if (path === '/api/auth/me') return linked.size ? success(account) : route.fulfill({ status: 401 })
    if (path === '/api/auth/social') return success({
      password_enabled: false,
      items: Object.keys(origins).map(provider => ({ provider, configured: true, linked: linked.has(provider) })),
    })
    if (!path.startsWith('/api/auth/social/')) return success({ items: [], pageNumber: 1, totalPages: 0 })
    const [, , , , name, action] = path.split('/')
    const provider = name.toUpperCase()
    if (request.method() === 'DELETE') {
      linked.delete(provider)
      return success(null)
    }
    if (action === 'callback') {
      callbacks.push([provider, request.postDataJSON()])
      if (provider === 'NAVER') return route.fulfill({ status: 400, json: { error: 'CANCELLED', error_message: '인증 취소' } })
      linked.add(provider)
      return success(account)
    }
    if (action !== (linked.size ? 'link' : 'login')) errors.push('unexpected action')
    return success({ authorization_url: origins[provider] + '/authorize' })
  })
  await page.goto('/')
  await button('카카오로 계속하기').waitFor()
  await screenshot('social-login.png')
  await button('카카오로 계속하기').click()
  await button('계정 연동').waitFor()
  assert.equal(new URL(page.url()).search, '')
  await button('계정 연동').click()
  await button('카카오 연동 해제').waitFor()
  assert.ok(await button('카카오 연동 해제').isDisabled())
  await button('Google 연동').click()
  await button('계정 연동').click()
  await button('Google 연동 해제').waitFor()
  async function checkWithdrawalPosition() {
    const dialog = await page.getByRole('dialog').boundingBox()
    const close = await button('닫기').boundingBox()
    const withdraw = await button('회원 탈퇴').boundingBox()
    assert.ok(withdraw.x > close.x + close.width)
    assert.ok(Math.abs(withdraw.y - close.y) < 2)
    assert.ok(dialog.x + dialog.width - withdraw.x - withdraw.width < 40)
    assert.ok(dialog.y + dialog.height - withdraw.y - withdraw.height < 40)
  }
  await checkWithdrawalPosition()
  await screenshot('social-linked.png')
  await page.setViewportSize({ width: 360, height: 800 })
  assert.ok(await page.evaluate(() => document.body.scrollWidth <= window.innerWidth))
  await checkWithdrawalPosition()
  await screenshot('social-linked-mobile.png')
  await button('회원 탈퇴').click()
  await page.getByRole('heading', { name: '회원 탈퇴' }).waitFor()
  await button('취소').click()
  await button('계정 연동').click()
  await button('Google 연동 해제').click()
  await button('연동 해제 확인').click()
  await button('Google 연동').waitFor()
  assert.ok(await button('카카오 연동 해제').isDisabled())
  await button('네이버 연동').click()
  await page.getByText('인증 취소').waitFor()
  await button('계정 연동').waitFor()
  await page.reload()
  await button('로그아웃').waitFor()
  assert.deepEqual(callbacks, [
    ['KAKAO', { code: 'example', state: 'mock', error: null }],
    ['GOOGLE', { code: 'example', state: 'mock', error: null }],
    ['NAVER', { code: null, state: 'mock', error: 'access_denied' }],
  ])
  assert.deepEqual(errors, [])
})

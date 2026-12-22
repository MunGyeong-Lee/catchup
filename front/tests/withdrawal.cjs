const assert = require('node:assert/strict')
const { chromium } = require(process.env.CATCHUP_PLAYWRIGHT_MODULE)
const { testCredentials, testApi } = require('./account.cjs')

// Run only against an isolated backend with the fake social provider and disposable storage.
async function run() {
  const baseURL = process.env.CATCHUP_BROWSER_URL
  assert.equal(process.env.CATCHUP_WITHDRAWAL_FIXTURE, 'isolated')
  assert.equal(new URL(baseURL).hostname, '127.0.0.1')
  const browser = await chromium.launch({ executablePath: process.env.CATCHUP_CHROMIUM })
  try {
    const page = await browser.newPage({ baseURL })
    page.setDefaultTimeout(10000)
    const api = testApi(page)
    const button = name => page.getByRole('button', { name, exact: true })
    const data = testCredentials()
    const subject = crypto.randomUUID()
    await page.route('https://**/*', route => {
      const url = new URL(route.request().url())
      if (!['accounts.google.com', 'kauth.kakao.com', 'nid.naver.com'].includes(url.host)) return route.abort()
      if (url.searchParams.get('state')?.startsWith('withdraw.')) {
        if (url.host === 'accounts.google.com') assert.equal(url.searchParams.get('max_age'), '0')
        if (url.host === 'kauth.kakao.com') assert.equal(url.searchParams.get('prompt'), 'login')
        if (url.host === 'nid.naver.com') assert.equal(url.searchParams.get('auth_type'), 'reauthenticate')
      }
      const callback = new URL(url.searchParams.get('redirect_uri'))
      assert.equal(callback.origin, baseURL)
      callback.searchParams.set('state', url.searchParams.get('state'))
      callback.searchParams.set('code', subject)
      return route.fulfill({ contentType: 'text/html', body: '<script>location.replace(' + JSON.stringify(callback.href) + ')</script>' })
    })
    assert.equal((await api.post('/api/auth/signup', { data })).status(), 201)
    assert.equal((await api.post('/api/auth/login', { data })).status(), 200)
    await page.goto('/')
    for (const social of [null, 'Google', '카카오', '네이버']) {
      if (social) await button(social + '로 계속하기').click()
      await button('계정 연동').click()
      await button('회원 탈퇴').click()
      if (!social) {
        await button('취소').click()
        assert.equal((await api.fetch('/api/auth/me', {})).status(), 200)
        await button('계정 연동').click()
        await button('회원 탈퇴').click()
      }
      if (social) {
        await button(social + '로 본인 확인').click()
      } else {
        const password = page.getByLabel('현재 비밀번호')
        await password.fill('wrong')
        await button('본인 확인').click()
        await page.getByRole('dialog').getByRole('alert').waitFor()
        await password.fill(data.password)
        await button('본인 확인').click()
      }
      const confirm = button('영구 삭제하고 탈퇴')
      await confirm.waitFor()
      assert.equal(await confirm.isEnabled(), false)
      assert.equal((await api.fetch('/api/auth/me', {})).status(), 200)
      await page.getByRole('dialog').getByRole('checkbox').check()
      const response = page.waitForResponse(result => result.url().endsWith('/withdrawal/confirm'))
      await confirm.click()
      assert.equal((await response).status(), 200)
      await page.getByText('계정과 자료를 영구 삭제했어요.').waitFor()
      assert.equal((await api.fetch('/api/auth/me', {})).status(), 401)
    }
  } finally {
    await browser.close()
  }
}

run().catch(error => { console.error(error); process.exitCode = 1 })

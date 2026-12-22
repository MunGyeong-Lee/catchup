const assert = require('node:assert/strict')
const { randomUUID } = require('node:crypto')
const { join } = require('node:path')
const { test } = require('node:test')
const { testApi, testCredentials } = require('./account.cjs')

const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM, CATCHUP_EXPORT_ARTIFACTS } = process.env

// Isolated server only. The provider fixture maps each synthetic code to a distinct identity.
test('merge three independent social accounts after reauthentication and explicit confirmation', {
  skip: process.env.CATCHUP_MERGE_E2E !== '1', timeout: 90000,
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  t.after(() => browser.close())
  const page = await browser.newPage({ baseURL: CATCHUP_BROWSER_URL })
  page.setDefaultTimeout(8000)
  const button = name => page.getByRole('button', { name, exact: true })
  const api = testApi(page)
  const user = async () => (await (await api.fetch('/api/auth/me', {})).json()).response.user_id
  const credentials = testCredentials()
  const providers = ['카카오', 'Google', '네이버']
  const ids = new Map()
  await page.route('https://cdn.jsdelivr.net/**', route => route.abort())
  await page.route('https://k.kakaocdn.net/**', route => route.abort())
  await page.route(/^https:\/\/(accounts\.google\.com|kauth\.kakao\.com|nid\.naver\.com)\//, route => {
    const url = new URL(route.request().url())
    if (!ids.has(url.origin)) ids.set(url.origin, randomUUID())
    const callback = new URL(url.searchParams.get('redirect_uri'))
    assert.equal(callback.origin, new URL(CATCHUP_BROWSER_URL).origin)
    callback.searchParams.set('state', url.searchParams.get('state'))
    callback.searchParams.set('code', ids.get(url.origin))
    return route.fulfill({ contentType: 'text/html', body: '<script>location.replace(' + JSON.stringify(callback.href) + ')</script>' })
  })
  await page.goto('/')
  const originals = new Set()
  for (const provider of providers) {
    await button(provider + '로 계속하기').click()
    await button('로그아웃').waitFor()
    originals.add(await user())
    const created = await api.post('/api/sources', {
      data: { source_type: 'WRITING_STYLE', name: provider, content: '요약형' },
    })
    assert.equal(created.status(), 201)
    await button('로그아웃').click()
    await button('로그인').waitFor()
  }
  assert.equal(originals.size, 3)
  assert.equal((await api.post('/api/auth/signup', { data: credentials })).status(), 201)
  assert.equal((await api.post('/api/auth/login', { data: credentials })).status(), 200)
  const owner = await user()
  assert.ok(!originals.has(owner))
  await page.reload()
  let count = 0
  for (const provider of providers) {
    const open = async () => {
      await button('계정 연동').click()
      await button(provider + ' 연동').click()
      await page.getByRole('heading', { name: provider + ' 계정을 통합할까요?' }).waitFor()
    }
    await open()
    const dialog = page.getByRole('dialog')
    assert.deepEqual(await dialog.locator('tbody tr').first().locator('td').allTextContents(), [String(count), '1', String(count + 1)])
    assert.ok(await button('계정 통합하기').isDisabled())
    if (count === 0) {
      await page.setViewportSize({ width: 360, height: 760 })
      assert.ok(await dialog.evaluate(element => element.scrollWidth <= element.clientWidth))
      if (CATCHUP_EXPORT_ARTIFACTS) await page.screenshot({ path: join(CATCHUP_EXPORT_ARTIFACTS, 'merge-mobile.png') })
      await button('취소').click()
      await dialog.waitFor({ state: 'hidden' })
      await page.setViewportSize({ width: 1200, height: 850 })
      await open()
      if (CATCHUP_EXPORT_ARTIFACTS) await page.screenshot({ path: join(CATCHUP_EXPORT_ARTIFACTS, 'merge-desktop.png') })
      await dialog.getByRole('checkbox').check()
      await dialog.getByLabel('현재 일반 계정 비밀번호').fill('incorrect-password')
      await button('계정 통합하기').click()
      await dialog.getByRole('alert').waitFor()
    }
    await dialog.getByRole('checkbox').check()
    await dialog.getByLabel('현재 일반 계정 비밀번호').fill(credentials.password)
    await button('계정 통합하기').click()
    await dialog.waitFor({ state: 'hidden' })
    count++
    assert.equal(await user(), owner)
    assert.equal((await (await api.fetch('/api/sources', {})).json()).response.totalElements, count)
    await button('로그아웃').click()
    await button(provider + '로 계속하기').click()
    await button('로그아웃').waitFor()
    assert.equal(await user(), owner)
  }
  const settings = (await (await api.fetch('/api/auth/social', {})).json()).response
  assert.ok(settings.password_enabled && settings.items.every(item => item.linked))
})

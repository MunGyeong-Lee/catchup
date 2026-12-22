const { loginFixture, testApi } = require('./account.cjs')
const assert = require('node:assert/strict')
const { test } = require('node:test')

const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM } = process.env

test('source registration and update fetch and display the saved detail', {
  skip: !(CATCHUP_BROWSER_URL && CATCHUP_PLAYWRIGHT_MODULE && CATCHUP_CHROMIUM),
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  t.after(() => browser.close())
  const page = await browser.newPage({ baseURL: CATCHUP_BROWSER_URL })
  page.setDefaultTimeout(5000)
  await loginFixture(page)
  await page.goto('/')
  const button = name => page.getByRole('button', { name, exact: true })
  await button('소스 등록').click()
  await page.getByRole('combobox', { name: '소스 유형' }).click()
  await page.getByRole('option', { name: '기타' }).click()
  await page.getByLabel('본문').fill('내용 확인')
  for (const [name, action] of [['저장 검증', '소스 등록'], ['변경 검증', '수정 저장']]) {
    await page.getByRole('textbox', { name: '소스 이름' }).fill(name)
    const detail = page.waitForResponse(response => response.request().method() === 'GET'
      && /\/api\/sources\/[^/]+$/.test(response.url()))
    await button(action).click()
    assert.equal((await (await detail).json()).response.name, name)
    await page.getByRole('heading', { name, exact: true }).waitFor()
    await page.locator('.toast-stack').getByText('저장했어요.', { exact: true }).waitFor()
    await button('알림 닫기').click()
    if (action === '소스 등록') {
      await button('← 소스 목록').click()
      await button(name + ' 수정').click()
    }
  }
})

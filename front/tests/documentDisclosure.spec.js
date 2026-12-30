import assert from 'node:assert/strict'
import { test } from 'node:test'
import { launchMockBrowser, mockBrowserUrl } from './browserGuard.cjs'
import { mockAccount } from './account.cjs'

const sources = [
  { sourceId: 1, sourceType: 'OTHER_TEXT', name: '주문 지연 개선' },
  { sourceId: 2, sourceType: 'GUIDE', name: '간결하게' },
  { sourceId: 3, sourceType: 'GUIDE', name: '구체적으로' },
  { sourceId: 4, sourceType: 'REFERENCE', name: '디자인 예시' },
]

for (const width of [1440, 390]) {
  test(`문서 분류 선택과 글꼴 라이선스 접기 · ${width}px`, { skip: !mockBrowserUrl }, async t => {
    const browser = await launchMockBrowser()
    t.after(() => browser.close())
    const page = await browser.newPage({ viewport: { width, height: 900 } })
    await page.emulateMedia({ reducedMotion: 'reduce' })
    page.setDefaultTimeout(5000)
    await page.route(mockBrowserUrl + '/api/**', route => {
      const items = new URL(route.request().url()).pathname === '/api/sources' ? sources : []
      return route.fulfill({ json: { error: null, response: {
        items, pageNumber: 1, totalPages: 1, totalElements: items.length, pageSize: 20,
      } } })
    })
    await mockAccount(page)
    await page.goto(mockBrowserUrl)
    const click = name => page.getByRole('button', { name, exact: true }).click()
    await click('내 문서')
    await click('새 문서 만들기')
    const license = page.locator('details').filter({ hasText: '글꼴 라이선스' })
    assert.equal(await license.evaluate(element => element.open), false)
    await license.locator('summary').press('Enter')
    assert.ok(await license.locator('summary').evaluate(element => element.matches(':focus-visible')))
    const links = license.locator('a[download]')
    assert.deepEqual(await links.allTextContents(), ['Noto Sans KR', 'Nanum Myeongjo', 'Nanum Gothic Coding'])
    for (const link of await links.all()) {
      const licenseText = await link.evaluate(async element => (await fetch(element.href)).text())
      assert.match(licenseText, /SIL OPEN FONT LICENSE/i)
      const download = page.waitForEvent('download')
      await link.click()
      assert.equal((await download).url(), await link.evaluate(element => element.href))
    }
    await license.locator('summary').press('Space')
    assert.equal(await license.evaluate(element => element.open), false)

    const dialog = page.locator('.document-setting-dialog')
    for (const [setting, name] of [['소스', '주문 지연 개선'], ['가이드', '간결하게'], ['레퍼런스', '디자인 예시']]) {
      await page.locator('.document-settings').getByRole('button', { name: setting }).click()
      const checkbox = dialog.getByRole('checkbox', { name })
      await checkbox.check()
      const summary = dialog.locator('summary').first()
      assert.equal((await summary.boundingBox()).height, 54)
      assert.equal(await summary.locator('svg:last-child').evaluate(icon => getComputedStyle(icon).transitionDuration), '0s')
      assert.ok(await dialog.evaluate(element => element.scrollWidth <= element.clientWidth))
      if (setting === '가이드') assert.ok(await dialog.getByRole('checkbox', { name: '구체적으로' }).isDisabled())
      await summary.click({ position: { x: 4, y: 27 } })
      assert.ok(await checkbox.isHidden())
      assert.match(await summary.innerText(), setting === '가이드' ? /1 \/ 1개 선택/ : /1개 선택/)
      await summary.press('Enter')
      assert.ok(await checkbox.isChecked())
      await click('완료')
    }
  })
}

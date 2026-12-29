import assert from 'node:assert/strict'
import { test } from 'node:test'
import { launchMockBrowser, mockBrowserUrl } from './browserGuard.cjs'
import { mockAccount } from './account.cjs'

for (const [isTemplate, width] of [[true, 1440], [false, 1440], [false, 390]]) {
  const menu = isTemplate ? '템플릿' : '내 문서'
  test(menu + ' ' + width + 'px에서 네 모서리를 끌어 크기를 조절하고 되돌린다', { skip: !mockBrowserUrl }, async t => {
    const browser = await launchMockBrowser()
    t.after(() => browser.close())
    const page = await browser.newPage({ viewport: { width, height: 960 } })
    page.setDefaultTimeout(5000)
    await page.route(mockBrowserUrl + '/api/**', route => route.fulfill({
      json: { error: null, response: { items: [], pageNumber: 1, totalPages: 1, totalElements: 0, pageSize: 20 } },
    }))
    await mockAccount(page)
    await page.goto(mockBrowserUrl)
    const button = name => page.getByRole('button', { name, exact: true })
    const click = name => button(name).click()
    await click(menu)
    if (isTemplate) await click('포트폴리오')
    await click(isTemplate ? '새 템플릿' : '새 문서 만들기')
    if (!isTemplate) {
      const type = page.locator('select:has(option[value="PORTFOLIO"])')
      if (!await type.isVisible()) await click(/^문서 유형/)
      await type.selectOption('PORTFOLIO')
      await click('완료')
    }
    await click(/^텍스트( 추가)?$/)
    const block = page.locator('.de-stage .de-block[data-selected=true]')
    const bounds = () => block.evaluate(element => {
      const rect = element.getBoundingClientRect()
      const canvas = element.parentElement.getBoundingClientRect()
      return { x: rect.x - canvas.x, y: rect.y - canvas.y, width: rect.width, height: rect.height }
    })
    async function drag(name, dx, dy) {
      await button(name).scrollIntoViewIfNeeded()
      const box = await button(name).boundingBox()
      const x = box.x + box.width / 2
      const y = box.y + box.height / 2
      assert.ok(await button(name).evaluate((element, point) =>
        element.contains(document.elementFromPoint(point.x, point.y)), { x, y }), name)
      await page.mouse.move(x, y)
      await page.mouse.down()
      await page.mouse.move(x + dx, y + dy, { steps: 6 })
      await page.mouse.up()
    }
    function checkBounds(actual, expected) {
      for (const key of Object.keys(expected)) {
        assert.ok(Math.abs(actual[key] - expected[key]) < 0.2, menu + ' ' + key + ' ' + actual[key] + ' != ' + expected[key])
      }
    }
    await block.scrollIntoViewIfNeeded()
    const initial = await bounds()
    await drag('이동', 60, 75)
    const moved = await bounds()
    checkBounds(moved, { ...initial, x: initial.x + 60, y: initial.y + 75 })
    for (const horizontal of ['왼쪽', '오른쪽']) {
      for (const vertical of ['위', '아래']) {
        const handle = horizontal + ' ' + vertical + ' 크기 조절'
        const dx = horizontal === '왼쪽' ? -18 : 18
        const dy = vertical === '위' ? -12 : 12
        await drag(handle, dx, dy)
        const expanded = await bounds()
        checkBounds(expanded, {
          x: moved.x + Math.min(dx, 0), y: moved.y + Math.min(dy, 0),
          width: moved.width + 18, height: moved.height + 12,
        })
        await click('실행취소')
        checkBounds(await bounds(), moved)
        await click('재실행')
        checkBounds(await bounds(), expanded)
        await drag(handle, -dx, -dy)
        checkBounds(await bounds(), moved)
      }
    }
    await drag('왼쪽 위 크기 조절', -100, -100)
    checkBounds(await bounds(), { ...initial, width: moved.width + 60, height: moved.height + 75 })
    await click('실행취소')
    await drag('오른쪽 아래 크기 조절', -300, -300)
    assert.deepEqual(await block.evaluate(element => [element.style.width, element.style.height]), ['0.1mm', '0.1mm'])
    async function expandEachCorner() {
      const before = await bounds()
      for (const horizontal of ['왼쪽', '오른쪽']) {
        for (const vertical of ['위', '아래']) {
          const dx = horizontal === '왼쪽' ? -24 : 24
          const dy = vertical === '위' ? -24 : 24
          await drag(horizontal + ' ' + vertical + ' 크기 조절', dx, dy)
          checkBounds(await bounds(), {
            x: before.x + Math.min(dx, 0), y: before.y + Math.min(dy, 0),
            width: before.width + 24, height: before.height + 24,
          })
          await click('실행취소')
          checkBounds(await bounds(), before)
        }
      }
    }
    await expandEachCorner()
    await click(/^선( 추가)?$/)
    await block.scrollIntoViewIfNeeded()
    await drag('이동', 40, 40)
    await expandEachCorner()
  })
}

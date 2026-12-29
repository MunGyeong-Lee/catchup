import assert from 'node:assert/strict'
import { test } from 'node:test'
import { launchMockBrowser, mockBrowserUrl } from './browserGuard.cjs'
import { mockAccount } from './account.cjs'

for (const isTemplate of [true, false]) for (const width of [1440, 390]) {
  const menu = isTemplate ? '템플릿' : '내 문서'
  test(menu + ' ' + width + 'px 페이지 탐색과 순서 변경을 분리한다', { skip: !mockBrowserUrl }, async t => {
    const browser = await launchMockBrowser()
    t.after(() => browser.close())
    const page = await browser.newPage({ viewport: { width, height: 900 } })
    page.setDefaultTimeout(4000)
    const writes = []
    await page.route(mockBrowserUrl + '/api/**', route => {
      const request = route.request()
      const ok = response => route.fulfill({ json: { error: null, response } })
      if (request.method() !== 'GET') {
        writes.push(request.postDataJSON())
        return ok({ ...writes.at(-1), templateId: 7, documentId: 42, revision: writes.length - 1, updatedAt: new Date().toISOString() })
      }
      return ok({ items: [], pageNumber: 1, totalPages: 1, totalElements: 0, pageSize: 20 })
    })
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
    const picker = page.getByLabel('페이지', { exact: true }).and(page.locator('select'))
    const viewport = page.locator('.de-scroll')
    const text = viewport.locator('.ProseMirror')
    const previous = button('이전 페이지')
    const next = button('다음 페이지')
    const order = button('페이지 순서')
    await previous.waitFor()
    for (const control of [previous, next, order]) assert.ok(await control.isDisabled())
    await page.getByRole('textbox', { name: isTemplate ? '템플릿 이름' : '제목', exact: true }).fill('페이지 테스트')
    const ids = []
    const labels = ['첫 번째 표지', '두 번째 소개', '세 번째 경력']
    for (const label of labels) {
      if (ids.length) await click('페이지 추가')
      ids.push(await picker.inputValue())
      await click('텍스트 추가')
      await text.fill(label)
    }
    const check = async (index, sequence = ids) => {
      assert.equal(await picker.inputValue(), ids[index])
      assert.deepEqual(await picker.locator('option').evaluateAll(options => options.map(option => option.value)), sequence)
      assert.equal(await text.textContent(), labels[index])
      assert.equal(await previous.isDisabled(), sequence[0] === ids[index])
      assert.equal(await next.isDisabled(), sequence.at(-1) === ids[index])
    }
    await check(2)
    await click('저장')
    await page.locator('.toast-bar[data-kind=success]').waitFor()
    const dirty = async () => isTemplate ? page.evaluate(() => {
      const event = new Event('beforeunload', { cancelable: true })
      return !window.dispatchEvent(event)
    }) : page.getByText('저장하지 않은 변경').isVisible()
    assert.equal(await dirty(), false)
    // Force overflow even when the paper fits the viewport.
    const style = await page.addStyleTag({ content: '.de-scroll { max-height: 100px }' })
    assert.ok(await viewport.evaluate(element => {
      element.scrollTop = 80
      return element.scrollTop > 0
    }))
    await previous.click()
    await check(1)
    assert.equal(await viewport.evaluate(element => element.scrollTop), 0)
    await style.evaluate(element => element.remove())
    if (!isTemplate && width === 1440) {
      await page.setViewportSize({ width, height: 700 })
      const canvas = page.locator('.document-canvas')
      await previous.focus()
      assert.ok(await canvas.evaluate(element => {
        element.scrollTop = element.scrollHeight
        return element.scrollTop > 0
      }))
      await page.keyboard.press('Enter')
      assert.equal(await canvas.evaluate(element => element.scrollTop), 0)
      await page.setViewportSize({ width, height: 900 })
    } else await previous.click()
    await check(0)
    await next.click()
    await check(1)
    await picker.selectOption(ids[2])
    await check(2)
    if (isTemplate) await click('2페이지')
    else await previous.click()
    await check(1)
    assert.equal(await dirty(), false)
    await order.press('Enter')
    const actions = page.getByRole('group', { name: '페이지 순서 변경' })
    assert.ok(await actions.evaluate(element => {
      const rect = element.getBoundingClientRect()
      return rect.left >= 0 && rect.right <= window.innerWidth &&
        [...element.children].every(button => {
          const bounds = button.getBoundingClientRect()
          return button.contains(document.elementFromPoint(bounds.right - 2, bounds.bottom - 6))
        }) &&
        [...element.children].every(button => button.scrollWidth <= button.clientWidth)
    }))
    await page.keyboard.press('Tab')
    assert.ok(await button('앞으로 한 칸 이동').evaluate(element => element === document.activeElement))
    await page.keyboard.press('Escape')
    assert.equal(await order.getAttribute('aria-expanded'), 'false')
    await order.click()
    await page.evaluate(() => window.dispatchEvent(new FocusEvent('blur')))
    assert.equal(await order.getAttribute('aria-expanded'), 'false')
    await order.click()
    await picker.focus()
    assert.equal(await order.getAttribute('aria-expanded'), 'false')
    await order.click()
    await picker.click()
    await page.keyboard.press('Escape')
    assert.equal(await order.getAttribute('aria-expanded'), 'false')
    await order.click()
    await click('앞으로 한 칸 이동')
    assert.equal(await order.getAttribute('aria-expanded'), 'false')
    await check(1, [ids[1], ids[0], ids[2]])
    assert.equal(await dirty(), true)
    await next.click()
    await check(0, [ids[1], ids[0], ids[2]])
    assert.equal(await dirty(), true)
    await click('실행취소')
    await check(0)
    await next.click()
    await click('재실행')
    await check(1, [ids[1], ids[0], ids[2]])
    await order.click()
    assert.ok(await button('앞으로 한 칸 이동').isDisabled())
    await click('뒤로 한 칸 이동')
    await check(1)
    assert.equal(writes.length, 1)
  })
}

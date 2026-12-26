const { browserUrl, requireDisposableApp } = require('./browserGuard.cjs')
const { loginFixture, testApi } = require('./account.cjs')
const assert = require('node:assert/strict')
const { test } = require('node:test')

test('saving a guide copy leaves the shared original unchanged', {
  skip: !browserUrl,
}, async () => {
  const browser = await requireDisposableApp()
  try {
    const page = await browser.newPage()
    page.setDefaultTimeout(10000)
    await loginFixture(page)
    const api = testApi(page)
    const preferences = '/api/writing-preferences'
    const { revision } = (await (await api.fetch(preferences, {})).json()).response
    assert.equal((await api.put(preferences, { data: { revision, tone: '간결하게' } })).status(), 200)
    const company = await api.post('/api/sources', { data: {
      source_type: 'TARGET_COMPANY', name: '지원처', company_name: '예시 회사',
    } })
    const companyId = (await company.json()).response.sourceId
    await page.addInitScript(() => {
      window.addEventListener('catchup:guide-saved', event => { window.savedGuide = event.detail })
    })
    page.on('dialog', dialog => dialog.dismiss())
    const click = name => page.getByRole('button', { name, exact: true }).click()
    async function save(label) {
      const pending = page.waitForResponse(response => response.url() === new URL('/api/sources', browserUrl).href
        && response.request().method() === 'POST')
      await click(label)
      const response = await pending
      assert.equal(response.status(), 201)
      return (await response.json()).response.sourceId
    }
    await page.goto(browserUrl)
    await click('소스 등록')
    await page.locator('#source-type').click()
    await page.getByRole('option', { name: '작성 가이드' }).click()
    await page.locator('#name').fill('공유 지침')
    await click('개인 작성 설정 추가 및 즐겨찾기 선택')
    assert.equal(await page.locator('#content').inputValue(), '문체 · 간결하게')
    await page.getByLabel('지원회사').selectOption(String(companyId))
    await page.locator('#content').fill('원래 내용')
    const originalId = await save('소스 등록')
    await page.getByText('원래 내용', { exact: true }).waitFor()
    assert.deepEqual(await page.evaluate(() => window.savedGuide), { sourceId: originalId, referenceIds: [], companyId })
    await click('← 소스 목록')
    await click('공유 지침 수정')
    await page.locator('#edit-content').fill('별도 내용')
    const copyId = await save('새 가이드로 복사')
    assert.notEqual(copyId, originalId)
    await page.getByText('별도 내용', { exact: true }).waitFor()
    const original = await api.get('/api/sources/' + originalId)
    assert.equal((await original.json()).response.content, '원래 내용')
  } finally {
    await browser.close()
  }
})

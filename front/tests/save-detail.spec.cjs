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

test('a new guide can attach a photo and reload the saved layout without changing its template', {
  skip: !(CATCHUP_BROWSER_URL && CATCHUP_PLAYWRIGHT_MODULE && CATCHUP_CHROMIUM),
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  t.after(() => browser.close())
  const page = await browser.newPage({ baseURL: CATCHUP_BROWSER_URL })
  page.setDefaultTimeout(5000)
  await loginFixture(page)
  const response = await testApi(page).post('/api/templates', { data: {
    title: '사진 템플릿', document_type: 'RESUME',
    structure: { pages: [{ orientation: 'PORTRAIT', blocks: [
      { id: 1, type: 'IMAGE_PLACEHOLDER', placement: { row: 1, column: 1, row_span: 4, column_span: 4 } },
      { id: 2, type: 'TEXT', placement: { row: 1, column: 5, row_span: 4, column_span: 4 } },
    ] }] },
  } })
  assert.equal(response.status(), 201, await response.text())
  const id = (await response.json()).response.template_id
  const button = name => page.getByRole('button', { name, exact: true })
  await page.goto('/')
  await button('내 문서').click()
  await button('문서 만들기').click()
  await page.getByRole('combobox', { name: '템플릿', exact: true }).selectOption(String(id))
  await button('고급 설정').click()
  await page.getByLabel('문서 제목').fill('사진 가이드')
  const imageSettings = page.getByRole('group', { name: '이미지 파일', exact: true })
  await imageSettings.waitFor()
  await page.locator('.guid-grid-paper button').nth(1).click()
  assert.equal(await imageSettings.count(), 0)
  await page.locator('.guid-grid-paper button').first().click()
  await button('이미지 첨부').click()
  const src = await page.evaluate(() => document.createElement('canvas').toDataURL())
  await page.locator('.photo-tools').getByLabel('이미지 파일').setInputFiles({
    name: 'photo.png', mimeType: 'image/png', buffer: Buffer.from(src.split(',')[1], 'base64'),
  })
  await button('90° 회전').click()
  await button('적용').click()
  const created = page.waitForResponse(item => item.request().method() === 'POST' && item.url().endsWith('/api/documents'))
  await button('직접 작성').click()
  const saved = await created
  assert.equal(saved.status(), 201, await saved.text())
  await page.getByRole('heading', { name: '저장된 가이드' }).waitFor()
  await button('이미지 교체 및 편집').waitFor()
  assert.equal(await page.locator('.freeform-board img').getAttribute('src'), src)
  const guidePath = '/api/documents/' + (await saved.json()).response.guid_id
  await button('알림 닫기').click()
  const layers = page.locator('.freeform-layer-list button')
  const backgroundImage = page.getByLabel('블록 배경 이미지')
  await layers.first().click()
  assert.equal(await backgroundImage.count(), 1)
  await layers.nth(1).click({ modifiers: ['Shift'] })
  assert.equal(await backgroundImage.count(), 0)
  assert.equal(await imageSettings.count(), 0)
  await layers.nth(1).click()
  assert.equal(await backgroundImage.count(), 0)
  assert.equal(await imageSettings.count(), 0)
  await layers.first().click()
  await button('이미지 교체 및 편집').waitFor()
  await layers.first().click({ modifiers: ['Shift'] })
  assert.equal(await imageSettings.count(), 0)
  await page.getByLabel('가이드 제목').fill('사진 가이드 수정')
  const detail = page.waitForResponse(item => item.request().method() === 'GET' && item.url().endsWith(guidePath))
  await button('가이드 저장').click()
  assert.equal((await (await detail).json()).response.title, '사진 가이드 수정')
  await page.locator('.toast-stack').getByText('저장했어요.', { exact: true }).waitFor()
  const template = await page.request.get('/api/templates/' + id)
  assert.ok(!(await template.json()).response.structure.pages[0].design)
})

const { loginFixture, testApi } = require('./account.cjs')
const assert = require('node:assert/strict')
const { test } = require('node:test')
const { join } = require('node:path')
const { randomUUID } = require('node:crypto')

const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM, CATCHUP_EXPORT_ARTIFACTS } = process.env
const configured = CATCHUP_BROWSER_URL && CATCHUP_PLAYWRIGHT_MODULE && CATCHUP_CHROMIUM && process.env.CATCHUP_LAYOUT_E2E === '1'

test('edits portfolio writing areas, checks live character limits and keeps the guide independent', {
  skip: configured ? false : 'Set CATCHUP_LAYOUT_E2E=1 and configure a disposable server with Chromium.',
  timeout: 90000,
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  const page = await browser.newPage({ baseURL: CATCHUP_BROWSER_URL, viewport: { width: 1440, height: 1050 } })
  await loginFixture(page)
  page.setDefaultTimeout(8000)
  const ids = []
  const failures = []
  page.on('pageerror', error => failures.push(error.message))
  t.after(async () => {
    try {
      for (const id of ids) await testApi(page).delete('/api/templates/' + id)
    } finally {
      await browser.close()
    }
  })
  const button = (name, scope = page) => scope.getByRole('button', { name, exact: true })
  const title = '영역 검증 ' + randomUUID().slice(0, 8)
  const field = label => page.getByLabel(label, { exact: true }).first()
  const editor = page.getByRole('textbox', { name: '블록 본문 편집' })
  const capacity = page.getByRole('status', { name: '작성 분량' })
  const area = page.locator('.writing-area')
  const block = page.locator('.freeform-block').first()
  const templatePath = '/api/templates'
  async function request(method, path, data) {
    const response = await testApi(page).fetch(path, { method, data })
    assert.ok(response.ok(), await response.text())
    return (await response.json()).response
  }
  async function numberInput(label, value) {
    await field(label).fill(String(value))
    await field(label).press('Enter')
  }
  const measured = () => page.waitForResponse(response => response.url().endsWith('/api/templates/block-capacity'))
  async function saveTemplate() {
    const [save] = await Promise.all([page.waitForResponse(response => response.request().method() === 'POST'
      && new URL(response.url()).pathname === templatePath), button('템플릿 저장').click()])
    assert.ok(save.ok(), await save.text())
    ids.push((await save.json()).response.template_id)
    return templatePath + '/' + ids[0]
  }
  await page.goto('/')
  await button('템플릿', page.getByRole('navigation', { name: '소스 카테고리' })).click()
  await button('템플릿 생성').click()
  await field('템플릿 제목').fill(title)
  await field('문서 유형').selectOption('PORTFOLIO')
  await button('블록 추가').click()
  await field('블록 제목').fill('경험')
  await numberInput('너비 (mm)', 120)
  await numberInput('높이 (mm)', 90)
  await field('최초 작성 방식').selectOption('AI')
  await button('본문 편집').click()
  await editor.waitFor()
  await page.keyboard.insertText('개요성과')
  assert.match(await capacity.innerText(), /4 \/ /)
  await page.keyboard.press('ArrowLeft')
  await page.keyboard.press('ArrowLeft')
  await button('작성 영역 삽입').click()
  await page.keyboard.press('ArrowRight')
  await page.keyboard.press('ArrowRight')
  await button('작성 영역 삽입').click()
  await button('편집 완료').click()
  assert.equal(await area.count(), 2)
  assert.match(await capacity.innerText(), /0 \/ /)
  await area.first().locator('summary').click()
  await field('영역 이름').fill('과정')
  await numberInput('분량 비율', 2)
  await numberInput('영역 글자 크기 (pt)', 13)
  await area.first().locator('summary').click()
  await area.last().locator('summary').click()
  await area.last().getByLabel('영역 이름').fill('개선 수치')
  await area.last().locator('summary').click()
  assert.deepEqual(await block.locator('.rich-area').allTextContents(), ['과정', '개선 수치'])
  const path = await saveTemplate()
  const initial = await request('GET', path)
  const selected = initial.structure.pages[0].blocks[0].id
  const design = initial.structure.pages[0].design.blocks[selected]
  assert.deepEqual(design.areas.map(item => item.name), ['과정', '개선 수치'])
  assert.equal(design.areas[0].style.fontSize, 13)
  assert.deepEqual(design.content.map(item => item.text ?? item.name), ['개요', '과정', '성과', '개선 수치'])
  await button('← 템플릿').click()
  await button(title).click()
  const [measurement] = await Promise.all([measured(), block.click()])
  assert.ok(measurement.ok(), await measurement.text())
  const result = (await measurement.json()).response
  assert.ok(result.areas[0].recommended > result.areas[1].recommended)
  assert.deepEqual(await block.locator('.rich-area').allTextContents(), ['과정', '개선 수치'])
  await button('블록 추가').click()
  await field('블록 제목').fill('직접 작성')
  await numberInput('세로 위치 (mm)', 100)
  await numberInput('너비 (mm)', 140)
  await numberInput('높이 (mm)', 32)
  const [normal] = await Promise.all([measured(), page.getByRole('textbox', { name: '기본 본문' }).fill('직접 작성')])
  const limit = (await normal.json()).response.recommended
  assert.ok(limit > 20)
  const [overRecommendation] = await Promise.all([measured(),
    page.getByRole('textbox', { name: '기본 본문' }).fill('i'.repeat(limit + 1))])
  const warning = (await overRecommendation.json()).response
  assert.equal(warning.current, limit + 1)
  assert.equal(warning.overflowLines, 0)
  await page.locator('.writing-capacity[data-status="warning"]').waitFor()
  const [overHeight] = await Promise.all([measured(),
    page.getByRole('textbox', { name: '기본 본문' }).fill('줄\n'.repeat(10))])
  const overflow = (await overHeight.json()).response
  assert.ok(overflow.current < limit)
  assert.ok(overflow.overflowLines > 0)
  await page.locator('.writing-capacity[data-status="overflow"]').waitFor()
  if (CATCHUP_EXPORT_ARTIFACTS) await page.screenshot({ path: join(CATCHUP_EXPORT_ARTIFACTS, 'writing-capacity.png') })
  const document = await request('POST', '/api/documents', { template_id: ids[0], title, guid_type: 'PORTFOLIO',
    pages: [{ page_number: 1, blocks: [{ block_id: selected }] }] })
  const guidePath = '/api/documents/' + document.guid_id
  try {
    await button('← 템플릿').click()
    await button('나가기').click()
    await button('내 문서').click()
    await button(title).click()
    await block.click()
    await field('블록 디자인 요청').fill('성과 수치 강조')
    await area.first().locator('summary').click()
    for (const label of ['소재', '작성 지침', '주의사항', '예시']) {
      await area.first().getByLabel(label, { exact: true }).fill(label + ' 내용')
    }
    const [saved] = await Promise.all([
      page.waitForResponse(response => new URL(response.url()).pathname === guidePath + '/design'),
      button('가이드 저장').click(),
    ])
    assert.ok(saved.ok(), await saved.text())
    const guide = await request('GET', guidePath)
    const updated = guide.template_structure.pages[0].design.blocks[selected]
    assert.equal(updated.designRequest, '성과 수치 강조')
    assert.deepEqual(updated.areas[0], { ...design.areas[0], material: '소재 내용', guidelines: '작성 지침 내용',
      cautions: '주의사항 내용', example: '예시 내용' })
    assert.deepEqual((await request('GET', path)).structure, initial.structure)
  } finally {
    await testApi(page).delete(guidePath)
  }
  assert.deepEqual(failures, [])
})

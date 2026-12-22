const { loginFixture, mockAccount, testApi } = require('./account.cjs')
const assert = require('node:assert/strict')
const { test } = require('node:test')
const { join } = require('node:path')
const { randomUUID } = require('node:crypto')

const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM, CATCHUP_EXPORT_ARTIFACTS } = process.env
const configured = CATCHUP_BROWSER_URL && CATCHUP_PLAYWRIGHT_MODULE && CATCHUP_CHROMIUM && process.env.CATCHUP_LAYOUT_E2E === '1'

test('creates, edits, groups and restores freeform and legacy templates on an isolated server', {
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
  const title = '자유 배치 ' + randomUUID().slice(0, 8)
  async function save(id) {
    const [response] = await Promise.all([page.waitForResponse(item => item.request().method() === (id ? 'PUT' : 'POST')
      && new URL(item.url()).pathname === '/api/templates' + (id ? '/' + id : '')), button('템플릿 저장').click()])
    const json = await response.json()
    assert.ok(response.ok(), JSON.stringify(json))
    if (!id) ids.push(json.response.template_id)
    return id || json.response.template_id
  }
  const read = async id => (await (await page.request.get('/api/templates/' + id)).json()).response.structure.pages
  const surface = page.getByLabel('블록 배치 용지').first()
  const blocks = surface.locator('[data-block-id]')
  const field = name => page.getByLabel(name, { exact: true }).first()
  async function setNumber(label, value) {
    await field(label).fill(String(value))
    await field(label).press('Enter')
  }
  const keyboardUndo = process.platform === 'darwin' ? 'Meta+z' : 'Control+z'
  await page.goto('/')
  await button('템플릿', page.getByRole('navigation', { name: '소스 카테고리' })).click()
  await button('템플릿 생성').click()
  await field('템플릿 제목').fill(title)
  await field('문서 유형').selectOption('PORTFOLIO')
  await button('블록 추가').click()
  await field('블록 제목').fill('성과')
  await field('블록 제목').press('Backspace')
  assert.equal(await blocks.count(), 1)
  await field('블록 제목').fill('성과')
  await surface.press('Backspace')
  assert.equal(await blocks.count(), 0)
  await surface.press(keyboardUndo)
  assert.equal(await blocks.count(), 1)
  await blocks.first().click()
  await page.getByRole('textbox', { name: '기본 본문' }).fill('첫 경험')
  await surface.press('Backspace')
  assert.equal(await blocks.count(), 1)
  await setNumber('가로 위치 (mm)', 8)
  await setNumber('세로 위치 (mm)', 9)
  await page.getByText('테두리', { exact: true }).click()
  await page.getByLabel('선 모양').selectOption('DASHED')
  await page.getByLabel('최초 작성 방식').selectOption('AI')
  await button('복제').click()
  await field('블록 제목').fill('복제본')
  await page.getByRole('textbox', { name: '기본 본문' }).fill('두 번째 경험')
  await button('1. 성과').click({ modifiers: ['Shift'] })
  await button('그룹 만들기').click()
  await setNumber('너비 (mm)', 130)
  await button('복제').click()
  assert.equal(await blocks.count(), 4)
  await surface.press(keyboardUndo)
  assert.equal(await blocks.count(), 2)
  await button('다시 실행').click()
  assert.equal(await blocks.count(), 4)
  await button('실행 취소').click()
  await page.getByText('공통 디자인', { exact: true }).click()
  await setNumber('본문 (pt)', 13)
  await button('페이지 추가').click()
  await button('블록 추가', page.getByRole('group', { name: '페이지 2', exact: true })).click()
  await page.getByLabel('용지 방향').nth(1).selectOption('LANDSCAPE')
  await page.getByRole('button', { name: '모든 페이지에 공통 디자인 적용' }).first().click()
  const id = await save()
  const saved = await read(id)
  const [first, second] = Object.values(saved[0].design.blocks)
  assert.equal(first.groupId, second.groupId)
  assert.ok(first.groupId)
  assert.deepEqual([first.width, first.x, second.x], [120, 8, 18])
  assert.equal(first.style.borders.top.style, 'DASHED')
  assert.equal(first.mode, 'AI')
  assert.equal(first.content[0].text, '첫 경험')
  assert.equal(second.content[0].text, '두 번째 경험')
  assert.equal(saved[1].design.commonStyle.body.fontSize, 13)
  assert.equal(saved[1].orientation, 'LANDSCAPE')
  await button('← 템플릿').click()
  await button(title).click()
  await surface.waitFor()
  assert.equal(await blocks.count(), 2)
  await button('1. 성과').click()
  await button('그룹 해제').click()
  await button('1. 성과').click()
  if (CATCHUP_EXPORT_ARTIFACTS) await page.screenshot({ path: join(CATCHUP_EXPORT_ARTIFACTS, 'layout.png') })
  await setNumber('세로 위치 (mm)', 15)
  await save(id)
  const updated = await read(id)
  assert.equal(Object.values(updated[0].design.blocks)[0].y, 15)
  await button('← 템플릿').click()
  await button('템플릿 생성').click()
  await field('템플릿 제목').fill(title + ' 기존')
  await button('격자 편집').click()
  await button('첫 빈 칸에 블록 추가').click()
  await blocks.first().click()
  await page.keyboard.press('Backspace')
  assert.equal(await blocks.count(), 0)
  await surface.press(keyboardUndo)
  assert.equal(await blocks.count(), 1)
  const gridId = await save()
  assert.equal((await read(gridId))[0].design, undefined)
  await button('← 템플릿').click()
  await button(title + ' 기존').click()
  await button('자유 배치로 전환').click()
  await save(gridId)
  assert.equal((await read(gridId))[0].design.margins.top, 20)
  await button('← 템플릿').click()
  const card = { id: 'performance', type: 'METRIC_CARD', title: '성과',
    items: [{ label: '매출', value: '15%', areaId: 'sales' }, { label: '비용', value: '8%', areaId: 'cost' }] }
  const template = (await (await page.request.get('/api/templates/' + id)).json()).response
  const blockId = template.structure.pages[0].blocks[0].id
  template.structure.pages[0].design.blocks[blockId].content = [card]
  const seeded = await testApi(page).put('/api/templates/' + id, {
    data: { title, document_type: 'PORTFOLIO', structure: template.structure },
  })
  assert.ok(seeded.ok(), await seeded.text())
  await button(title).click()
  await button('1. 성과').click()
  await button('복제').click()
  await surface.press('ArrowDown')
  await field('블록 제목').fill('성과 사본')
  await save(id)
  const cardPage = (await read(id))[0]
  const copiedId = cardPage.blocks.find(block => block.title === '성과 사본').id
  const original = cardPage.design.blocks[blockId]
  const copied = cardPage.design.blocks[copiedId]
  assert.deepEqual(original.content, [card])
  assert.deepEqual(copied.content, [card])
  assert.equal(copied.y, original.y + 6)
  assert.deepEqual(failures, [])
})

test('guide settings follow the paper height and stack on narrow screens', {
  skip: !(CATCHUP_BROWSER_URL && CATCHUP_PLAYWRIGHT_MODULE && CATCHUP_CHROMIUM),
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  t.after(() => browser.close())
  const page = await browser.newPage({ viewport: { width: 1440, height: 720 } })
  page.setDefaultTimeout(4000)
  const guide = {
    guid_id: 42, title: '배치 확인', guid_type: 'RESUME', updated_at: '2026-12-15T10:00:00Z',
    template_structure: { pages: [{ orientation: 'PORTRAIT', blocks: [
      { id: 1, title: '자기소개', type: 'TEXT', placement: { row: 1, column: 1, row_span: 2, column_span: 6 } },
    ] }] },
    pages: [{ page_number: 1, blocks: [{ block_id: 1 }] }],
  }
  await page.route('**/api/**', route => {
    const path = new URL(route.request().url()).pathname
    const response = path === '/api/documents/42' ? guide
      : { items: path === '/api/documents' ? [guide] : [], pageNumber: 1, totalPages: 1 }
    return route.fulfill({ json: { error: null, response } })
  })
  await mockAccount(page)
  await page.goto(CATCHUP_BROWSER_URL)
  const button = name => page.getByRole('button', { name, exact: true })
  await button('가이드 목록').click()
  await button(guide.title).click()
  await button('자유 배치로 전환').click()
  const board = page.locator('.freeform-board')
  const settings = page.locator('.freeform-settings')
  await settings.waitFor()
  const checkHeight = async () => {
    const left = await board.boundingBox()
    const right = await settings.boundingBox()
    assert.equal(right.y, left.y)
    assert.equal(right.height, left.height)
  }
  await checkHeight()
  await settings.getByText('공통 디자인', { exact: true }).click()
  await page.getByLabel('용지 방향').selectOption('LANDSCAPE')
  await checkHeight()
  await page.setViewportSize({ width: 390, height: 844 })
  const paper = await board.boundingBox()
  const panel = await settings.boundingBox()
  assert.ok(panel.y >= paper.y + paper.height && panel.height > 0)
})

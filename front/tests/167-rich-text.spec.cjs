const { loginFixture, testApi } = require('./account.cjs')
const assert = require('node:assert/strict')
const { test } = require('node:test')
const { join } = require('node:path')
const { randomUUID } = require('node:crypto')

const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM, CATCHUP_EXPORT_ARTIFACTS } = process.env
const configured = CATCHUP_BROWSER_URL && CATCHUP_PLAYWRIGHT_MODULE && CATCHUP_CHROMIUM && process.env.CATCHUP_LAYOUT_E2E === '1'

test('edits selected text, paragraphs, dividers and a generated card on a template', {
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
  const title = '본문 서식 ' + randomUUID().slice(0, 8)
  const card = { id: 'metrics', type: 'METRIC_CARD', title: '성과', items: [
    { label: '매출', value: '15%', areaId: 'sales' }, { label: '비용', value: '5%', areaId: 'cost' },
  ] }
  const blocks = [1, 2].map(id => ({ id, type: 'TEXT', title: id === 1 ? '소개' : '성과',
    placement: { row: id === 1 ? 1 : 8, column: 1, row_span: 6, column_span: 12 } }))
  const design = { margins: { top: 15, right: 15, bottom: 15, left: 15 }, blocks: {
    1: { x: 0, y: 0, width: 170, height: 100, zIndex: 1, mode: 'MANUAL', content: [{ id: 'intro', type: 'TEXT', text: '도입' }] },
    2: { x: 0, y: 105, width: 170, height: 80, zIndex: 2, mode: 'AI', content: [card] },
  } }
  const created = await testApi(page).post('/api/templates', { data: {
    title, document_type: 'PORTFOLIO', structure: { pages: [{ orientation: 'PORTRAIT', blocks, design }] },
  } })
  assert.ok(created.ok(), await created.text())
  const id = (await created.json()).response.template_id
  ids.push(id)
  await page.goto('/')
  await button('템플릿', page.getByRole('navigation', { name: '소스 카테고리' })).click()
  await button(title).click()
  const intro = page.locator('.freeform-block[data-block-id="1"]').first()
  const metrics = page.locator('.freeform-block[data-block-id="2"]').first()
  const editor = page.getByRole('textbox', { name: '블록 본문 편집' })
  const toolbar = page.getByRole('toolbar', { name: '텍스트 서식' })
  const control = name => toolbar.getByLabel(name, { exact: true })
  async function setNumber(label, value) {
    await control(label).fill(String(value))
    await control(label).press('Enter')
  }
  await intro.dblclick()
  await editor.waitFor()
  await page.keyboard.press('ControlOrMeta+a')
  await page.keyboard.insertText('개발 성과')
  await page.keyboard.press('Shift+ArrowLeft')
  await page.keyboard.press('Shift+ArrowLeft')
  await button('굵게').click()
  await setNumber('글자 크기', 18)
  await control('문단 정렬').selectOption('CENTER')
  await page.keyboard.press('ArrowRight')
  await page.keyboard.press('Enter')
  await button('서식 초기화').click()
  await control('문단 정렬').selectOption('LEFT')
  await control('목록').selectOption('NUMBER')
  await page.keyboard.insertText('프로젝트')
  await page.keyboard.press('Shift+Enter')
  await page.keyboard.insertText('기여도')
  await button('구분선 추가').click()
  await control('선 종류').selectOption('DASHED')
  await setNumber('선 두께', 2)
  if (CATCHUP_EXPORT_ARTIFACTS) await page.screenshot({ path: join(CATCHUP_EXPORT_ARTIFACTS, 'rich-edit.png') })
  await button('편집 완료').click()
  await metrics.dblclick()
  const field = editor.locator('[data-card-field="value"]').first()
  await field.click()
  await field.evaluate(element => window.getSelection().selectAllChildren(element))
  await page.keyboard.insertText('20%')
  await setNumber('글자 크기', 16)
  assert.equal(await button('구분선 추가').count(), 0)
  await intro.click()
  await metrics.getByText('20%').waitFor()
  await button('실행 취소').click()
  await metrics.getByText('15%').waitFor()
  await button('다시 실행').click()
  await metrics.getByText('20%').waitFor()
  await intro.dblclick()
  await editor.waitFor()
  await page.keyboard.insertText('취소할 내용')
  await page.keyboard.press('Escape')
  assert.ok(!(await intro.innerText()).includes('취소할 내용'))
  const path = '/api/templates/' + id
  const [save] = await Promise.all([page.waitForResponse(response => response.request().method() === 'PUT'
    && new URL(response.url()).pathname === path), button('템플릿 저장').click()])
  assert.ok(save.ok(), await save.text())
  const saved = (await (await page.request.get(path)).json()).response.structure.pages[0].design.blocks
  const [heading, paragraph, divider] = saved[1].content
  assert.equal(heading.align, 'CENTER')
  assert.deepEqual(heading.runs, [{ text: '개발 ' }, { text: '성과', bold: true, fontSize: 18 }])
  assert.equal(paragraph.list, 'NUMBER')
  assert.equal(paragraph.text, '프로젝트\n기여도')
  assert.deepEqual([divider.type, divider.style, divider.width], ['DIVIDER', 'DASHED', 2])
  assert.deepEqual(saved[2].content, [{ ...card, items: [
    { ...card.items[0], value: '20%', valueStyle: { fontSize: 16 } }, card.items[1],
  ] }])
  await button('← 템플릿').click()
  await button(title).click()
  await metrics.getByText('20%').waitFor()
  assert.equal(await intro.locator('hr').evaluate(element => element.style.borderTopStyle), 'dashed')
  assert.deepEqual(failures, [])
})

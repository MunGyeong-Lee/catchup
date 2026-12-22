const { loginFixture, testApi } = require('./account.cjs')
const assert = require('node:assert/strict')
const { randomUUID } = require('node:crypto')
const { test } = require('node:test')
const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM, CATCHUP_LAYOUT_E2E } = process.env

// Only run against a disposable schema through the real Vite proxy.
test('edits card fields on the guide canvas and preserves the source and neighboring page', {
  skip: !(CATCHUP_BROWSER_URL && CATCHUP_PLAYWRIGHT_MODULE && CATCHUP_CHROMIUM && CATCHUP_LAYOUT_E2E === '1'),
  timeout: 120000,
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  const page = await browser.newPage({ baseURL: CATCHUP_BROWSER_URL, viewport: { width: 1440, height: 960 } })
  await loginFixture(page)
  page.setDefaultTimeout(15000)
  const title = '카드 편집 ' + randomUUID().slice(0, 8)
  const button = name => page.getByRole('button', { name, exact: true })
  async function request(method, path, data) {
    const response = await testApi(page).fetch(path, { method, data })
    const result = await response.json()
    assert.ok(response.ok(), JSON.stringify(result))
    return result.response
  }

  const card = { type: 'METRIC_CARD', id: 'card', title: '팀 성과', items: [
    { id: 'latency', label: '응답 시간', value: '260ms', areaId: 'latency' },
    { id: 'throughput', label: '처리량', value: '80건', areaId: 'count' },
  ] }
  const pages = ['AI', 'MANUAL'].map((mode, index) => ({
    orientation: 'PORTRAIT', blocks: [{ id: index + 1, type: 'TEXT', title: '측정 결과',
      placement: { column: 1, row: 1, column_span: 12, row_span: 6 } }],
    design: { margins: { left: 15, right: 15, top: 15, bottom: 15 },
      commonStyle: { body: { fontSize: 11, color: '#102030' } },
      blocks: { [index + 1]: { mode, x: 5, y: 5, width: 165, height: 95, zIndex: 1,
        content: index ? [{ id: 'text', type: 'TEXT', text: '다른 페이지' }] : [card] } } },
  }))
  let templatePath
  let documentPath
  t.after(async () => {
    try {
      if (documentPath) await request('DELETE', documentPath)
      if (templatePath) await request('DELETE', templatePath)
    } finally {
      await browser.close()
    }
  })
  const template = await request('POST', '/api/templates', { title, document_type: 'PORTFOLIO', structure: { pages } })
  templatePath = '/api/templates/' + template.template_id
  const original = await request('GET', templatePath)
  const guide = await request('POST', '/api/documents', {
    template_id: template.template_id, title, guid_type: 'PORTFOLIO',
    pages: pages.map((_, index) => ({ page_number: index + 1, blocks: [{ block_id: index + 1 }] })),
  })
  documentPath = '/api/documents/' + guide.guid_id
  const before = await request('GET', documentPath)
  const open = async () => {
    await page.goto('/')
    await button('가이드 목록').click()
    await button(title).click()
  }
  await open()
  const block = page.locator('.freeform-block[data-block-id="1"]')
  await block.dblclick()
  const editor = page.getByRole('textbox', { name: '블록 본문 편집' })
  const value = editor.locator('[data-card-field=value]').first()
  await value.click()
  await value.evaluate(field => window.getSelection().selectAllChildren(field))
  await page.keyboard.insertText('140ms')
  assert.equal(await value.textContent(), '140ms')
  await button('편집 완료').click()
  await block.getByText('140ms').waitFor()
  await button('배치 실행 취소').click()
  await block.getByText('260ms').waitFor()
  await button('배치 다시 실행').click()
  await block.getByText('140ms').waitFor()
  const [save] = await Promise.all([
    page.waitForResponse(response => new URL(response.url()).pathname === documentPath + '/design'),
    button('가이드 저장').click(),
  ])
  assert.equal(save.status(), 200)
  const updated = await request('GET', documentPath)
  const [first, second] = updated.template_structure.pages
  assert.deepEqual(second, before.template_structure.pages[1])
  assert.deepEqual(first.design.commonStyle, before.template_structure.pages[0].design.commonStyle)
  const editedCard = first.design.blocks[1].content[0]
  assert.deepEqual(editedCard, { ...card, items: [{ ...card.items[0], value: '140ms' }, card.items[1]] })
  assert.equal(updated.bodies[0].content, '팀 성과\n응답 시간 140ms\n처리량 80건')
  assert.deepEqual(await request('GET', templatePath), original)
  // Reload restores the current editor from history and fetches the saved document again.
  await page.reload({ waitUntil: 'commit' })
  const restored = await page.waitForResponse(response =>
    response.request().method() === 'GET' && new URL(response.url()).pathname === documentPath)
  assert.equal(restored.status(), 200)
  const { response: restoredGuide } = await restored.json()
  assert.equal(restoredGuide.guid_id, guide.guid_id)
  assert.deepEqual(restoredGuide.bodies, updated.bodies)
  assert.deepEqual(restoredGuide.template_structure, updated.template_structure)
  await block.getByText('140ms').waitFor()
  const response = await testApi(page).post(documentPath + '/export', { data: { format: 'PDF' } })
  assert.equal(response.status(), 200)
  const { getDocument } = await import('pdfjs-dist/legacy/build/pdf.mjs')
  const file = getDocument({ data: new Uint8Array(await response.body()) })
  try {
    const pdf = await file.promise
    const content = await (await pdf.getPage(1)).getTextContent()
    const text = content.items.map(item => item.str).join('')
    assert.match(text, /140ms/)
    assert.doesNotMatch(text, /260ms/)
  } finally {
    await file.destroy()
  }
})

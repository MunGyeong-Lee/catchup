const { loginFixture, testApi } = require('./account.cjs')
const assert = require('node:assert/strict')
const { test } = require('node:test')
const { randomUUID } = require('node:crypto')

const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM } = process.env
const configured = CATCHUP_BROWSER_URL && CATCHUP_PLAYWRIGHT_MODULE && CATCHUP_CHROMIUM && process.env.CATCHUP_REFERENCE_E2E === '1'

for (const type of ['PORTFOLIO', 'RESUME', 'CAREER_DESCRIPTION']) {
  test(type + ' saves, replaces and removes design references', {
    skip: configured ? false : 'Set CATCHUP_REFERENCE_E2E=1 and configure a disposable server with Chromium.',
    timeout: 90000,
  }, t => checkReferences(t, type))
}

async function checkReferences(t, type) {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  const page = await browser.newPage({ baseURL: CATCHUP_BROWSER_URL, viewport: { width: 1440, height: 1050 } })
  await loginFixture(page)
  page.setDefaultTimeout(8000)
  const failures = []
  page.on('pageerror', error => failures.push(error.message))
  const title = '레퍼런스 ' + randomUUID().slice(0, 8)
  const button = name => page.getByRole('button', { name, exact: true })
  const panel = page.getByRole('region', { name: '디자인 레퍼런스' })
  const missing = page.getByText('AI 자동 생성에는 문서 디자인 요청사항 또는 레퍼런스 파일이 필요해요.')
  let templatePath
  let guidePath
  t.after(async () => {
    try {
      if (guidePath) await testApi(page).delete(guidePath)
      if (templatePath) await testApi(page).delete(templatePath)
    } finally {
      await browser.close()
    }
  })
  async function request(method, path, data) {
    const response = await testApi(page).fetch(path, { method, data })
    const json = await response.json()
    assert.ok(response.ok(), JSON.stringify(json))
    return json.response
  }
  async function openGuide() {
    await page.goto('/')
    await button('내 문서').click()
    await button(title).click()
    await page.locator('.portfolio-references[aria-busy="false"]').waitFor()
  }
  async function choose(name, file) {
    const [picker] = await Promise.all([page.waitForEvent('filechooser'), button(name).click()])
    await picker.setFiles(file)
  }
  const blocks = [{ id: 1, title: '도입', type: 'TEXT', placement: { row: 1, column: 1, column_span: 10, row_span: 4 } }]
  const design = { margins: { top: 15, right: 15, bottom: 15, left: 15 }, blocks: {
    1: { x: 0, y: 0, width: 170, height: 100, zIndex: 1, mode: 'AI', content: [] },
  } }
  const template = await request('POST', '/api/templates', { title, document_type: type,
    structure: { pages: [{ orientation: 'PORTRAIT', blocks, design }] } })
  templatePath = '/api/templates/' + template.template_id
  const guide = await request('POST', '/api/documents', { title, template_id: template.template_id,
    guid_type: type, pages: [{ page_number: 1, blocks: [{ block_id: 1 }] }] })
  guidePath = '/api/documents/' + guide.guid_id
  const original = await request('GET', guidePath)
  await openGuide()
  if (type === 'PORTFOLIO') await missing.waitFor()
  await choose('파일 추가', { name: 'invalid.txt', mimeType: 'text/plain', buffer: Buffer.from('invalid') })
  await panel.getByRole('alert').waitFor()
  await choose('파일 추가', { name: 'invalid.pdf', mimeType: 'application/pdf', buffer: Buffer.from('invalid') })
  await panel.getByText(/손상 여부/).waitFor()
  const image = Buffer.from(await page.evaluate(() => {
    const canvas = document.createElement('canvas')
    const context = canvas.getContext('2d')
    context.fillStyle = 'navy'
    context.fillRect(10, 10, 100, 50)
    return canvas.toDataURL('image/webp').split(',')[1]
  }), 'base64')
  await choose('파일 추가', { name: '시안.webp', mimeType: 'image/webp', buffer: image })
  const link = panel.getByRole('link', { name: '시안.webp' })
  await link.waitFor()
  await missing.waitFor({ state: 'hidden' })
  const url = await link.getAttribute('href')
  assert.deepEqual(await (await page.request.get(url)).body(), image)
  await page.reload()
  await link.waitFor()
  await missing.waitFor({ state: 'hidden' })
  const pdf = await page.pdf({ pageRanges: '1' })
  await choose('시안.webp 교체', { name: '시안.pdf', mimeType: 'application/pdf', buffer: pdf })
  const replaced = panel.getByRole('link', { name: '시안.pdf' })
  await replaced.waitFor()
  assert.equal((await page.request.get(url)).status(), 404)
  assert.deepEqual(await (await page.request.get(await replaced.getAttribute('href'))).body(), pdf)
  await button('시안.pdf 삭제').click()
  await replaced.waitFor({ state: 'hidden' })
  if (type === 'PORTFOLIO') await missing.waitFor()
  assert.deepEqual(await request('GET', guidePath + '/references'), [])
  assert.equal((await request('GET', guidePath)).updated_at, original.updated_at)
  assert.deepEqual(failures, [])
}

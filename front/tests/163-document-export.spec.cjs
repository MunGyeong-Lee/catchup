const { loginFixture, testApi } = require('./account.cjs')
const assert = require('node:assert/strict')
const { randomUUID } = require('node:crypto')
const { readFile, writeFile } = require('node:fs/promises')
const { join } = require('node:path')
const { test } = require('node:test')

const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM, CATCHUP_EXPORT_ARTIFACTS } = process.env
const configured = CATCHUP_BROWSER_URL && CATCHUP_PLAYWRIGHT_MODULE && CATCHUP_CHROMIUM
  && process.env.CATCHUP_EXPORT_E2E === '1'

async function readPdfPages(bytes) {
  const { getDocument } = await import('pdfjs-dist/legacy/build/pdf.mjs')
  const task = getDocument({ data: new Uint8Array(bytes) })
  try {
    const pdf = await task.promise
    const pages = []
    for (let number = 1; number <= pdf.numPages; number++) {
      const page = await pdf.getPage(number)
      const { items } = await page.getTextContent()
      pages.push({ bounds: page.view, content: items.map(({ str, transform }) => ({ str, transform })) })
    }
    return pages
  } finally {
    await task.destroy()
  }
}

// Requires Vite backed by an isolated Spring/PostgreSQL instance. No routes are mocked.
test('previews unsaved text, checks overflow and downloads selected pages with the real backend', {
  skip: configured ? false : 'Set CATCHUP_EXPORT_E2E=1 and the browser variables for a disposable schema.',
  timeout: 120000,
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  const page = await browser.newPage({ baseURL: CATCHUP_BROWSER_URL, viewport: { width: 1440, height: 960 } })
  await loginFixture(page)
  page.setDefaultTimeout(15000)
  const title = '출력 검증 ' + randomUUID().slice(0, 8)
  const button = name => page.getByRole('button', { name, exact: true })
  const body = page.getByRole('textbox', { name: '본문', exact: true })
  const pages = [
    { orientation: 'PORTRAIT', blocks: [
      { id: 1, type: 'TEXT', title: '지원 동기', placement: { row: 1, column: 1, column_span: 5, row_span: 3 } },
      { id: 2, type: 'TEXT', title: '주요 경험', placement: { row: 1, column: 8, column_span: 5, row_span: 3 } },
      { id: 3, type: 'TABLE', title: '경력', placement: { row: 6, column: 1, column_span: 12, row_span: 5 } },
    ] },
    { orientation: 'LANDSCAPE', blocks: [
      { id: 4, type: 'TEXT', title: '계획', placement: { row: 2, column: 2, column_span: 6, row_span: 4 } },
    ] },
  ]
  async function request(method, path, data) {
    const response = await testApi(page).fetch(path, { method, data })
    const json = await response.json()
    assert.ok(response.ok(), `${method} ${path} ${response.status()} ${JSON.stringify(json)}`)
    return json.response
  }

  let templateId
  let guidePath
  t.after(async () => {
    try {
      if (guidePath) await request('DELETE', guidePath)
      if (templateId) await request('DELETE', '/api/templates/' + templateId)
    } finally {
      await browser.close()
    }
  })

  templateId = (await request('POST', '/api/templates', {
    title, document_type: 'RESUME', structure: { pages },
  })).template_id
  const guide = await request('POST', '/api/documents', {
    template_id: templateId, title, guid_type: 'RESUME',
    pages: pages.map(({ blocks }, index) => ({
      page_number: index + 1, blocks: blocks.map(block => ({ block_id: block.id })),
    })),
  })
  guidePath = '/api/documents/' + guide.guid_id
  const getGuide = () => request('GET', guidePath)
  const { updated_at: tableVersion } = await request('PUT', guidePath + '/tables', {
    expected_updated_at: (await getGuide()).updated_at, page_number: 1, block_id: 3,
    header: ['기간', '담당 업무'], rows: [['2026년', '서버 개발']],
  })
  await request('PATCH', guidePath + '/bodies', {
    expected_updated_at: tableVersion, guid_type: 'RESUME',
    bodies: [{ page_number: 1, block_id: 2, content: '오른쪽 경력' }],
  })
  const initial = await getGuide()
  const waitExport = () => page.waitForResponse(response => new URL(response.url()).pathname === guidePath + '/export')
  const capture = async name => {
    if (CATCHUP_EXPORT_ARTIFACTS) await page.screenshot({ path: join(CATCHUP_EXPORT_ARTIFACTS, name + '.png') })
  }

  let previewPages
  async function download(extension, stem = 'guide') {
    const [download, response] = await Promise.all([
      page.waitForEvent('download'), waitExport(), button('내려받기').click(),
    ])
    assert.equal(response.status(), 200)
    assert.equal(download.suggestedFilename(), '지원서.' + extension)
    const bytes = await readFile(await download.path())
    const signature = extension === 'pdf' ? '%PDF' : extension === 'jpg' ? '\xff\xd8' : 'PK'
    assert.equal(bytes.subarray(0, signature.length).toString('latin1'), signature)
    if (extension === 'pdf' && stem === 'guide') assert.deepEqual(await readPdfPages(bytes), previewPages)
    if (CATCHUP_EXPORT_ARTIFACTS) await download.saveAs(join(CATCHUP_EXPORT_ARTIFACTS, stem + '.' + extension))
    return response.request().postDataJSON()
  }
  await page.goto('/')
  await button('가이드 목록').click()
  await button(title).click()
  await body.fill('왼쪽 미저장 본문')
  const [preview] = await Promise.all([waitExport(), button('완성본 미리보기').click()])
  assert.equal(preview.status(), 200)
  assert.deepEqual(preview.request().postDataJSON().bodies, [
    { page_number: 1, block_id: 1, content: '왼쪽 미저장 본문' },
  ])
  previewPages = await readPdfPages(await preview.body())
  assert.equal(previewPages.length, 2)
  const left = previewPages[0].content.find(item => item.str === '왼쪽 미저장 본문')
  const right = previewPages[0].content.find(item => item.str === '오른쪽 경력')
  assert.ok(left.transform[4] < right.transform[4])
  assert.equal(left.transform[5], right.transform[5])
  assert.ok(previewPages[0].content.find(item => item.str === '서버 개발').transform[5] < left.transform[5])
  assert.deepEqual(previewPages[1].content, [])
  if (CATCHUP_EXPORT_ARTIFACTS) await writeFile(join(CATCHUP_EXPORT_ARTIFACTS, 'preview.pdf'), await preview.body())
  const firstPage = page.locator('canvas[aria-label="1페이지 미리보기"]')
  await firstPage.waitFor()
  const waitForInk = () => page.waitForFunction(() => {
    const canvas = document.querySelector('.export-paper canvas')
    const pixels = canvas.getContext('2d').getImageData(0, 0, canvas.width, canvas.height).data
    return pixels.some((value, index) => index % 4 === 0 && value < 100 && pixels[index + 3] > 0)
  })
  await waitForInk()
  await capture('preview')
  await button('확대').click()
  await page.getByText('125%', { exact: true }).waitFor()
  await button('축소').click()
  await button('너비 맞춤').click()
  await button('전체 화면').click()
  await button('전체 화면 종료').click()
  await page.getByRole('dialog').getByRole('button', { name: '다음 페이지' }).click()
  await page.locator('canvas[aria-label="2페이지 미리보기"]').waitFor()
  await page.getByRole('dialog').getByRole('button', { name: '1페이지로 이동' }).click()
  await button('편집으로 돌아가기').click()
  assert.equal(await body.inputValue(), '왼쪽 미저장 본문')
  assert.deepEqual(await getGuide(), initial)

  await page.getByLabel('파일명').fill('지원서')
  await button('완성본 미리보기').click()
  await firstPage.waitFor()
  await download('pdf')
  await button('편집으로 돌아가기').click()
  assert.equal((await getGuide()).bodies.find(item => item.block_id === 1).content, '왼쪽 미저장 본문')
  await page.getByLabel('다운로드 형식').selectOption('DOCX')
  await page.getByText(/Word 사용 환경/).waitFor()
  await download('docx')
  await page.getByLabel('다운로드 형식').selectOption('JPG')
  assert.equal((await download('zip')).dpi, 150)
  await page.getByLabel('해상도').selectOption('300')
  await page.getByLabel('페이지 범위').selectOption('current')
  const single = await download('jpg')
  assert.deepEqual(single.pages, [1])
  assert.equal(single.dpi, 300)
  await page.getByLabel('페이지 범위').selectOption('custom')
  assert.ok(await button('내려받기').isDisabled())
  await page.getByLabel('2페이지', { exact: true }).check()
  await page.getByLabel('다운로드 형식').selectOption('PDF')
  await page.getByLabel('파일명').fill('빈 페이지')
  const [blank, blankResponse] = await Promise.all([
    page.waitForEvent('download'), waitExport(), button('내려받기').click(),
  ])
  assert.deepEqual(blankResponse.request().postDataJSON().pages, [2])
  assert.equal(blank.suggestedFilename(), '빈 페이지.pdf')
  assert.deepEqual(await readPdfPages(await readFile(await blank.path())), [previewPages[1]])
  if (CATCHUP_EXPORT_ARTIFACTS) await blank.saveAs(join(CATCHUP_EXPORT_ARTIFACTS, 'blank.pdf'))

  await page.getByLabel('페이지 범위').selectOption('all')
  await page.getByLabel('파일명').fill('지원서')
  const oversized = '긴 문단을 배치합니다.\n'.repeat(30)
  await body.fill(oversized)
  await button('완성본 미리보기').click()
  const edit = page.getByRole('button', { name: /1페이지 · 지원 동기 .*초과 · 수정하기/ })
  await edit.waitFor()
  assert.ok(await button('내려받기').isDisabled())
  await firstPage.waitFor()
  await waitForInk()
  await capture('overflow')
  await edit.click()
  assert.equal(await body.inputValue(), oversized)
  const [blocked] = await Promise.all([waitExport(), button('내려받기').click()])
  assert.equal(blocked.status(), 422)
  await edit.waitFor()
  assert.equal((await getGuide()).bodies.find(item => item.block_id === 1).content, oversized)
  await body.fill('수정한 원문')
  await edit.waitFor({ state: 'hidden' })
  await page.getByLabel('페이지 범위').selectOption('current')
  assert.deepEqual((await download('pdf', 'corrected')).pages, [1])

  // Convert an existing guide without modifying the source template or its body associations.
  await button('자유 배치로 전환').click()
  await button('1. 지원 동기').click()
  const position = page.getByLabel('가로 위치 (mm)', { exact: true })
  await position.fill('22')
  await position.blur()
  await button('배치 실행 취소').click()
  assert.equal(await position.inputValue(), '0')
  await button('배치 다시 실행').click()
  assert.equal(await position.inputValue(), '22')
  await page.getByLabel('최초 작성 방식').selectOption('AI')
  await body.fill('변경한 자유 배치 본문')
  const [layoutPreview] = await Promise.all([waitExport(), button('완성본 미리보기').click()])
  assert.equal(layoutPreview.status(), 200)
  const previewBytes = await layoutPreview.body()
  const design = layoutPreview.request().postDataJSON().designs[1]
  assert.equal(design.blocks[1].x, 22)
  assert.equal(design.blocks[1].mode, 'AI')
  assert.equal((await getGuide()).template_structure.pages[0].design, undefined)
  await button('편집으로 돌아가기').click()
  const [layoutSave] = await Promise.all([
    page.waitForResponse(response => new URL(response.url()).pathname === guidePath + '/design'),
    button('가이드 저장').click(),
  ])
  assert.equal(layoutSave.status(), 200)
  const edited = await getGuide()
  assert.equal(edited.template_structure.pages[0].design.blocks[1].x, 22)
  assert.equal(edited.bodies.find(item => item.block_id === 1).content, '변경한 자유 배치 본문')
  assert.equal(edited.bodies.find(item => item.block_id === 2).content, '오른쪽 경력')
  assert.equal((await request('GET', '/api/templates/' + templateId)).structure.pages[0].design, undefined)
  await page.goto('/')
  await button('가이드 목록').click()
  await button(title).click()
  await button('1. 지원 동기').click()
  assert.equal(await position.inputValue(), '22')
  assert.equal(await body.inputValue(), '변경한 자유 배치 본문')
  const downloaded = await requestPdf(page, guidePath)
  assert.deepEqual(await readPdfPages(downloaded), await readPdfPages(previewBytes))
})

async function requestPdf(page, guidePath) {
  const response = await testApi(page).post(guidePath + '/export', { data: { format: 'PDF' } })
  assert.equal(response.status(), 200)
  return response.body()
}

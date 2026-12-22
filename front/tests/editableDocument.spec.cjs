const assert = require('node:assert/strict')
const { test } = require('node:test')
const { readFile, writeFile } = require('node:fs/promises')
const { join } = require('node:path')
const { loginFixture, testApi } = require('./account.cjs')
const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM, CATCHUP_EXPORT_ARTIFACTS } = process.env

// The isolated Spring fixture supplies the outline, evidence keys and structured design responses.
test('generates editable facts, saves individual cells and regenerates only unlocked blocks', {
  skip: process.env.CATCHUP_EDITABLE_FIXTURE !== '1', timeout: 90000,
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  const page = await browser.newPage({ viewport: { width: 1440, height: 1050 } })
  page.setDefaultTimeout(10000)
  t.after(async () => {
    if (!t.passed) console.log(await page.locator('body').innerText())
    await browser.close()
  })
  await loginFixture(page)
  await page.route('**/api/ai/connection', route => route.fulfill({ json: { error: null, response: {
    connectionStatus: 'READY', generationAvailable: true, usageLimitReached: false, operationStatus: 'IDLE',
  } } }))
  const api = testApi(page)
  async function request(path, data) {
    const response = await api.fetch('/api/' + path, data ? { method: 'POST', data } : {})
    const payload = await response.json()
    assert.ok(response.ok(), JSON.stringify(payload))
    return payload.response
  }
  await request('sources', { source_type: 'EXPERIENCE', name: '정산', title: '정산 프로젝트',
    organization: '정산팀', contribution: '정산 배치 재처리 구현', outcome: '실패 건수 30% 감소' })
  await request('sources', { source_type: 'CERTIFICATION', name: '자격증', certificate_name: 'SQLD', issued_on: '2024-06-21' })
  const button = name => page.getByRole('button', { name, exact: true })
  const accepted = () => page.waitForResponse(r => r.url().endsWith('/generation-jobs') && r.status() === 202)
  async function complete(response) {
    const id = (await response.json()).response.job_id
    for (let attempt = 0; attempt < 100; attempt++) {
      const job = await request('generation-jobs/' + id)
      if (job.result || job.status === 'FAILED') {
        assert.equal(job.result?.application_status, 'APPLIED', JSON.stringify(job))
        return
      }
      await new Promise(resolve => setTimeout(resolve, 100))
    }
    assert.fail('Generation timed out')
  }
  await page.goto(CATCHUP_BROWSER_URL)
  await button('내 문서').click()
  await button('문서 만들기').click()
  await page.getByLabel('작성 요청 (선택)').fill('정산 설계')
  const [draft, receipt] = await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/documents/drafts')), accepted(), button('바로 생성').click(),
  ])
  const path = 'documents/' + (await draft.json()).response.guid_id
  await complete(receipt)
  const detail = await request(path)
  const design = detail.template_structure.pages[0].design
  assert.ok(detail.writing_plan.flow)
  assert.deepEqual(design.blocks[1].content.map(item => item.list || item.role || item.type),
    ['heading', 'subheading', 'DIVIDER', 'BULLET', 'NUMBER'])
  assert.equal(design.blocks[1].content[0].runs[0].bold, true)
  assert.ok(design.blocks[1].content[0].runs[0].fontSize > design.blocks[1].content[3].runs[0].fontSize)
  const certificate = design.blocks[2].content[0]
  assert.equal(certificate.title, 'Certifications')
  assert.equal(certificate.variant, 'COLUMNS')
  assert.equal(certificate.items.length, 1)
  assert.equal(certificate.items[0].label, 'SQLD')
  assert.equal(certificate.items[0].value, '2024.06.21')
  assert.doesNotMatch(JSON.stringify(design), /data:image|외부회사/)
  assert.ok(Object.values(design.blocks).every(block => block.overflowLines === 0))
  await button('이력서').click()
  const block = page.locator('.freeform-block[data-block-id="2"]')
  await block.dblclick()
  const editor = page.getByRole('textbox', { name: '블록 본문 편집' })
  const cell = editor.locator('[data-card-field=label]')
  await cell.click()
  await cell.evaluate(field => window.getSelection().selectAllChildren(field))
  await page.keyboard.insertText('SQLD 자격증')
  await button('편집 완료').click()
  const [saved] = await Promise.all([page.waitForResponse(r => r.url().endsWith(path + '/design')), button('가이드 저장').click()])
  assert.equal(saved.status(), 200)
  await page.reload()
  await block.getByText('SQLD 자격증').waitFor()
  const edited = (await request(path)).template_structure.pages[0].design.blocks[2]
  assert.equal(edited.content[0].items[0].value, '2024.06.21')
  await button('AI 재생성').click()
  const dialog = page.getByRole('dialog', { name: 'AI 재생성' })
  await dialog.getByRole('radio', { name: '블록만' }).check()
  assert.ok(await button('재생성 시작').isDisabled())
  await dialog.getByRole('checkbox', { name: /프로젝트/ }).check()
  const [regenerated] = await Promise.all([accepted(), button('재생성 시작').click()])
  assert.deepEqual(regenerated.request().postDataJSON().targets, [{ page_number: 1, block_id: 1 }])
  await complete(regenerated)
  const final = await request(path)
  assert.deepEqual(final.template_structure.pages[0].design.blocks[2], edited)
  const versions = await request(path + '/versions?page_number=1&page_size=10')
  assert.equal(versions.items[0].reason, 'REGENERATION')
  await button('이력서').click()
  const [preview] = await Promise.all([page.waitForResponse(r => r.url().endsWith(path + '/export')),
    button('완성본 미리보기').click()])
  assert.equal(preview.status(), 200)
  const canvas = page.locator('canvas[aria-label="1페이지 미리보기"]')
  await canvas.waitFor()
  if (CATCHUP_EXPORT_ARTIFACTS) {
    await page.waitForFunction(element => {
      const context = element.getContext('2d')
      return context.getImageData(0, 0, element.width, element.height).data
        .some((value, index, data) => index % 4 === 0 && value < 100 && data[index + 3] === 255)
    }, await canvas.elementHandle())
    const pixels = await canvas.evaluate(element => element.toDataURL().split(',')[1])
    await writeFile(join(CATCHUP_EXPORT_ARTIFACTS, 'preview.png'), Buffer.from(pixels, 'base64'))
    await writeFile(join(CATCHUP_EXPORT_ARTIFACTS, 'preview.pdf'), await preview.body())
    await writeFile(join(CATCHUP_EXPORT_ARTIFACTS, 'saved.json'), JSON.stringify({ final, versions }, null, 2))
  }
  const { getDocument } = await import('pdfjs-dist/legacy/build/pdf.mjs')
  async function readPage(bytes) {
    const task = getDocument({ data: new Uint8Array(bytes) })
    try {
      const pdf = await task.promise
      assert.equal(pdf.numPages, 1)
      const paper = await pdf.getPage(1)
      const { items } = await paper.getTextContent()
      const text = items.map(item => item.str).join(' ')
      for (const phrase of ['정산 프로젝트', '정산팀', '정산 배치 재처리 구현', '30%', 'Certifications', 'SQLD 자격증', '2024.06.21']) {
        assert.ok(text.includes(phrase), text)
      }
      for (const { transform, width, height } of items) {
        const [, , , , left, bottom] = transform
        assert.ok(left >= 0 && bottom >= 0 && left + width <= paper.view[2] && bottom + height <= paper.view[3])
      }
      return items.map(({ str, transform }) => ({ str, transform }))
    } finally {
      await task.destroy()
    }
  }
  const previewItems = await readPage(await preview.body())
  await button('편집으로 돌아가기').click()
  for (const format of ['PDF', 'DOCX']) {
    await page.getByLabel('다운로드 형식').selectOption(format)
    const [file] = await Promise.all([page.waitForEvent('download'), button('내려받기').click()])
    if (CATCHUP_EXPORT_ARTIFACTS) await file.saveAs(join(CATCHUP_EXPORT_ARTIFACTS, 'document.' + format.toLowerCase()))
    assert.equal(await file.failure(), null)
    const bytes = await readFile(await file.path())
    console.log(format, bytes.length)
    if (format === 'PDF') assert.deepEqual(await readPage(bytes), previewItems)
  }
  await request('sources', { source_type: 'EXPERIENCE', name: '추가 경험', title: '주문 프로젝트',
    contribution: '주문 배치 구현', organization: 'Java Spring', start_month: '2024-01', outcome: '처리 시간 10% 감소' })
  await button('← 가이드 상세 닫기').click()
  await button('문서 만들기').click()
  await page.getByLabel('작성 요청 (선택)').fill('정산 설계')
  await button('고급 설정').click()
  await page.getByLabel('AI 초안의 블록을 두 열로 배치').check()
  await page.getByLabel('프로젝트 항목이 있으면 경험별로 블록 추가').check()
  const [repeated] = await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/documents/drafts')), button('계획 먼저 검토').click(),
  ])
  const reviewPath = 'documents/' + (await repeated.json()).response.guid_id
  const review = await request(reviewPath)
  const layout = review.template_structure.pages[0]
  assert.deepEqual(layout.blocks.map(block => block.title), ['프로젝트', '프로젝트', '자격증'])
  assert.equal(layout.design.blocks[2].x, 92)
  assert.ok(Object.values(layout.design.blocks).every(item => item.content.length === 0))
  assert.ok(!layout.design.commonStyle)
  assert.notDeepEqual(review.pages[0].blocks[0].materials.source_ids, review.pages[0].blocks[1].materials.source_ids)
  await button('계획 저장').click()
  const [picker] = await Promise.all([page.waitForEvent('filechooser'), button('파일 추가').click()])
  const image = await page.evaluate(() => {
    const canvas = document.createElement('canvas')
    const context = canvas.getContext('2d')
    context.fillStyle = 'navy'
    context.fillText('ADsP 2024.09.20', 20, 40)
    return canvas.toDataURL().split(',')[1]
  })
  await picker.setFiles({ name: 'example.png', mimeType: 'image/png', buffer: Buffer.from(image, 'base64') })
  await page.getByRole('link', { name: 'example.png' }).waitFor()
  const [reviewReceipt] = await Promise.all([accepted(), button('전체 생성').click()])
  await complete(reviewReceipt)
  const reviewed = await request(reviewPath)
  assert.doesNotMatch(JSON.stringify(reviewed.template_structure), /example[.]png|data:image|ADsP|2024[.]09[.]20/)
  const reviewedDesign = reviewed.template_structure.pages[0].design
  assert.deepEqual(reviewedDesign.blocks[1].content.map(item => item.variant ?? item.role),
    ['heading', 'TAGS', 'TIMELINE', 'TABLE'])
  assert.ok(Object.values(reviewedDesign.blocks).every(item => item.overflowLines === 0))
  for (const fact of ['주문 프로젝트', '주문 배치 구현', '처리 시간 10% 감소', '정산 프로젝트', 'SQLD']) {
    assert.ok(JSON.stringify(reviewed.bodies).includes(fact))
  }
  if (CATCHUP_EXPORT_ARTIFACTS) await writeFile(join(CATCHUP_EXPORT_ARTIFACTS, 'reference.json'), JSON.stringify(reviewed, null, 2))
  for (const format of ['PDF', 'DOCX']) {
    const exported = await api.post('/api/' + reviewPath + '/export', { data: { format } })
    assert.equal(exported.status(), 200)
    const bytes = await exported.body()
    assert.ok(!bytes.includes(Buffer.from(image, 'base64')))
    if (CATCHUP_EXPORT_ARTIFACTS) await writeFile(join(CATCHUP_EXPORT_ARTIFACTS, 'reference.' + format.toLowerCase()), bytes)
  }
})

const assert = require('node:assert/strict')
const { test } = require('node:test')
const { loginFixture, testApi } = require('./account.cjs')
const { CATCHUP_BROWSER_URL, CATCHUP_CHROMIUM, CATCHUP_PLAYWRIGHT_MODULE } = process.env

// An isolated Spring server supplies deterministic outline and plan providers.
test('creates from type alone, reviews without generating and recovers without replay', {
  skip: process.env.CATCHUP_DRAFT_FIXTURE !== '1',
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  const page = await browser.newPage({ viewport: { width: 375, height: 820 } })
  page.setDefaultTimeout(7000)
  t.after(async () => {
    if (!t.passed) console.log(await page.locator('body').innerText())
    await browser.close()
  })
  await loginFixture(page)
  const api = testApi(page)
  const button = name => page.getByRole('button', { name, exact: true })
  const get = async path => (await (await api.fetch('/api/' + path, {})).json()).response
  const writes = []
  page.on('response', response => {
    const path = new URL(response.url()).pathname
    const method = response.request().method()
    if (path.startsWith('/api/documents') && method !== 'GET') {
      writes.push([method, path, response.status()])
      console.log(method, path, response.status())
    }
  })
  await page.goto(CATCHUP_BROWSER_URL)
  await button('내 문서').click()
  await button('문서 만들기').click()
  assert.equal(await page.getByLabel('문서 제목').inputValue(), '이력서')
  assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth))
  if (process.env.CATCHUP_DRAFT_SCREENSHOTS) {
    await page.screenshot({ path: process.env.CATCHUP_DRAFT_SCREENSHOTS + '/create.png', fullPage: true })
  }
  const created = () => page.waitForResponse(r => r.url().endsWith('/documents/drafts') && r.status() === 201)
  const first = created()
  await button('바로 생성').dblclick()
  const id = (await (await first).json()).response.guid_id
  await button('문서 만들기').waitFor()
  const path = '/api/documents/' + id
  assert.deepEqual(writes, [['POST', '/api/documents/drafts', 201], ['POST', path + '/writing-plan', 200],
    ['PUT', path + '/writing-plan', 200], ['POST', path + '/generation-jobs', 202]])
  const detail = await get('documents/' + id)
  assert.equal(detail.pages[0].blocks.length, 2)
  assert.ok(detail.writing_plan.flow)
  assert.match(detail.writing_plan.sections['1:b1'].missing, /소재/)
  await button('문서 만들기').click()
  await page.getByLabel('문서 유형').selectOption('COVER_LETTER')
  const second = created()
  await button('계획 먼저 검토').click()
  const reviewId = (await (await second).json()).response.guid_id
  const flow = page.getByLabel('전체 흐름')
  await flow.waitFor()
  assert.ok(await flow.inputValue())
  const initial = await get('documents/' + reviewId)
  assert.ok(!initial.writing_plan?.flow)
  if (process.env.CATCHUP_DRAFT_SCREENSHOTS) {
    await page.screenshot({ path: process.env.CATCHUP_DRAFT_SCREENSHOTS + '/review.png' })
  }
  await flow.fill('검토 후 변경')
  await button('계획 저장').click()
  await flow.waitFor({ state: 'hidden' })
  const saved = await get('documents/' + reviewId)
  assert.equal(saved.writing_plan.flow, '검토 후 변경')
  assert.deepEqual(saved.bodies, initial.bodies)
  assert.deepEqual(saved.template_structure, initial.template_structure)
  assert.equal(writes.length, 7)
  await page.reload()
  await button('문서 작성 계획').click()
  assert.equal(await flow.inputValue(), '검토 후 변경')
  await button('닫기').click()
  await page.goBack()
  await button('문서 만들기').click()
  const rules = page.getByLabel('작성 요청 (선택)')
  await rules.fill('한도')
  await button('고급 설정').click()
  await page.getByLabel('작성 예시').fill('직접 선택')
  await button('고급 설정').click()
  await button('바로 생성').click()
  await page.getByText(/사용 한도/).waitFor()
  assert.equal(await rules.inputValue(), '한도')
  await rules.fill('미연결')
  await button('바로 생성').click()
  await page.getByText(/ChatGPT 연결이 없어요/).waitFor()
  await button('고급 설정').click()
  assert.equal(await page.getByLabel('작성 예시').inputValue(), '직접 선택')
  const manual = created()
  await button('직접 작성').click()
  const manualId = (await (await manual).json()).response.guid_id
  await page.getByRole('heading', { name: '저장된 가이드' }).waitFor()
  assert.equal((await get('documents/' + manualId)).pages[0].blocks[0].example, '직접 선택')
  assert.equal((await get('templates?page_number=1&page_size=10')).totalElements, 0)
  assert.equal(writes.length, 10)
  await page.goBack()
  await button('문서 만들기').click()
  await page.getByLabel('문서 제목').fill('한도 이후 계획 편집')
  const failure = created()
  await button('바로 생성').click()
  const failedId = (await (await failure).json()).response.guid_id
  await button('계획 다시 시도').waitFor()
  assert.equal(writes.length, 12)
  await flow.fill('수동으로 보존한 계획')
  await button('계획 저장').click()
  await flow.waitFor({ state: 'hidden' })
  assert.equal((await get('documents/' + failedId)).writing_plan.flow, '수동으로 보존한 계획')
  assert.equal(writes.length, 13)
})

test('keeps explicit settings and chosen posting matches through a template change and generation', {
  skip: process.env.CATCHUP_DRAFT_FIXTURE !== '1',
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  t.after(() => browser.close())
  const page = await browser.newPage()
  page.setDefaultTimeout(8000)
  await loginFixture(page)
  const api = testApi(page)
  const request = async (method, path, data) => {
    const response = await api.fetch('/api/' + path, { method, data })
    const payload = await response.json()
    assert.ok(response.ok(), JSON.stringify(payload))
    return payload.response
  }
  const source = data => request('POST', 'sources', data)
  const cert = await source({ source_type: 'CERTIFICATION', name: '클라우드 자격증', certificate_name: 'AWS', issued_on: '2025-06-21' })
  const fact = await source({ source_type: 'EXPERIENCE', name: '정산 프로젝트', title: '정산', contribution: '정산 배치 재처리' })
  const company = await source({ source_type: 'TARGET_COMPANY', name: '정산 회사', company_name: '정산 회사',
    job_title: '백엔드', content: '정산 배치 재처리 필수', job_description: 'AWS 모니터링 우대' })
  const ref = await source({ source_type: 'REFERENCE', name: '작성 참고', content: '간결한 예시' })
  const template = await request('POST', 'templates', { title: '경력 양식', document_type: 'RESUME',
    writing_settings: { global: { tone: '기본 문체' } },
    structure: { pages: [{ orientation: 'PORTRAIT', blocks: [{ id: 1, type: 'TEXT', title: '경력',
      placement: { row: 1, column: 1, column_span: 12, row_span: 2 } }] }] } })
  const button = name => page.getByRole('button', { name, exact: true })
  await page.goto(CATCHUP_BROWSER_URL)
  await button('내 문서').click()
  await button('문서 만들기').click()
  await page.getByLabel('작성 요청 (선택)').fill('자격 강조')
  await page.getByText('레퍼런스와 작성 설정', { exact: true }).click()
  await page.getByLabel('작성 참고', { exact: true }).check()
  await page.getByText('지원회사와 소재 선택', { exact: true }).click()
  await page.getByText('지원회사 공고로 소재 찾기', { exact: true }).click()
  await page.locator('.document-materials details').getByRole('button', { name: '정산 회사 선택' }).click()
  await button('공고 분석 및 소재 추천').click()
  const match = name => page.locator('.job-match').filter({ hasText: name })
  await match('클라우드 자격증').getByText('추천 선택').click()
  await match('정산 프로젝트').getByText('추천 제외').click()
  await page.getByRole('combobox', { name: '템플릿', exact: true }).selectOption(String(template.template_id))
  await page.getByLabel('문서 제목').fill('지원 문서')
  assert.equal(await page.getByLabel('작성 요청 (선택)').inputValue(), '자격 강조')
  await button('고급 설정').click()
  await page.getByLabel('직접 입력 문체').fill('직접 지정한 문체')
  await button('고급 설정').click()
  const accepted = page.waitForResponse(r => r.url().endsWith('/generation-jobs') && r.status() === 202)
  await button('바로 생성').click()
  const response = await accepted
  const detail = await request('GET', new URL(response.url()).pathname.slice(5).replace('/generation-jobs', ''))
  const materials = detail.pages[0].blocks[0].materials
  assert.equal(materials.company_id, company.sourceId)
  assert.deepEqual(materials.recommended_ids, [cert.sourceId])
  assert.deepEqual(materials.excluded_source_ids, [fact.sourceId])
  assert.deepEqual(detail.writing_settings.overrides.global.references, [ref.sourceId])
  assert.equal(detail.writing_settings.overrides.global.rules, '자격 강조')
  assert.equal(detail.writing_plan.sections['1:b1'].tone, '직접 지정한 문체')
  assert.deepEqual(detail.writing_plan.sections['1:b1'].sourceIds, [cert.sourceId])
  const jobId = (await response.json()).response.job_id
  for (let attempt = 0; attempt < 40; attempt++) {
    const job = await request('GET', 'generation-jobs/' + jobId)
    if (job.result) {
      assert.deepEqual(job.result.drafts[0].source_ids, [cert.sourceId])
      return
    }
    await new Promise(resolve => setTimeout(resolve, 100))
  }
  assert.fail('생성 결과 대기 시간 초과')
})

test('applies an owned fact from type alone and allows changing or clearing recommendations before writing', {
  skip: process.env.CATCHUP_DRAFT_FIXTURE !== '1',
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  t.after(() => browser.close())
  const page = await browser.newPage({ viewport: { width: 375, height: 820 } })
  page.setDefaultTimeout(8000)
  await loginFixture(page)
  const api = testApi(page)
  const request = async (method, path, data) => {
    const response = await api.fetch('/api/' + path, { method, data })
    const payload = await response.json()
    assert.ok(response.ok(), JSON.stringify(payload))
    return payload.response
  }
  const source = data => request('POST', 'sources', data)
  const certificate = async name => source({ source_type: 'CERTIFICATION', name, certificate_name: name, issued_on: '2025-06-21' })
  const aws = await certificate('AWS')
  const sql = await certificate('SQLD')
  await source({ source_type: 'REFERENCE', name: '타인 문서', content: '개인정보와 타인 경력' })
  await source({ source_type: 'TARGET_COMPANY', name: '타 회사', company_name: '타 회사', content: '다른 공고' })
  const company = await source({ source_type: 'TARGET_COMPANY', name: '정산 회사', company_name: '정산 회사',
    job_title: '백엔드', content: '정산 배치 재처리 필수', job_description: 'AWS 모니터링 우대' })
  const other = await browser.newPage()
  await loginFixture(other)
  const foreign = await testApi(other).post('/api/sources', { data: {
    source_type: 'CERTIFICATION', name: '타 계정', certificate_name: '타 계정', issued_on: '2025-06-21',
  } })
  assert.equal(foreign.status(), 201)
  await other.close()
  const button = name => page.getByRole('button', { name, exact: true })
  const savedId = async action => {
    const [created] = await Promise.all([
      page.waitForResponse(r => r.url().endsWith('/documents/drafts') && r.status() === 201),
      button(action).click(),
    ])
    return (await created.json()).response.guid_id
  }
  const detail = id => request('GET', 'documents/' + id)
  await page.goto(CATCHUP_BROWSER_URL)
  await button('내 문서').click()
  await button('문서 만들기').click()
  assert.ok(await page.getByLabel('빈 위치에 내 사실 소재 자동 추천').isChecked())
  const accepted = page.waitForResponse(r => r.url().endsWith('/generation-jobs') && r.status() === 202)
  const id = await savedId('바로 생성')
  const jobId = (await (await accepted).json()).response.job_id
  let job
  for (let attempt = 0; attempt < 60; attempt++) {
    job = await request('GET', 'generation-jobs/' + jobId)
    if (job.result || job.status === 'FAILED') break
    await new Promise(resolve => setTimeout(resolve, 100))
  }
  assert.equal(job.result?.application_status, 'APPLIED', JSON.stringify(job))
  assert.deepEqual(job.result.drafts[0].source_ids, [aws.sourceId])
  const applied = await detail(id)
  assert.equal(applied.bodies[0].content, 'AWS 2025.06.21')
  assert.deepEqual(applied.writing_plan.sections['1:b1'].sourceIds, [aws.sourceId])
  assert.deepEqual(applied.pages[0].blocks[0].materials.source_ids, [sql.sourceId, aws.sourceId])
  assert.equal(applied.pages[0].blocks[1].materials, null)
  console.log('APPLIED', id, jobId, applied.bodies[0].content, job.result.drafts[0].source_ids)
  await button('문서 만들기').click()
  const review = await savedId('계획 먼저 검토')
  const dialog = page.getByRole('dialog', { name: '문서 작성 계획' })
  const selected = dialog.getByLabel('AWS', { exact: true })
  const alternate = dialog.getByLabel('SQLD', { exact: true })
  await selected.waitFor()
  assert.ok(await selected.isChecked())
  assert.equal(await dialog.getByRole('checkbox').count(), 2)
  await dialog.getByText(/명칭과 취득일/).first().waitFor()
  await selected.uncheck()
  await alternate.check()
  if (process.env.CATCHUP_DRAFT_SCREENSHOTS) {
    await page.screenshot({ path: process.env.CATCHUP_DRAFT_SCREENSHOTS + '/recommendations.png' })
  }
  await button('계획 저장').click()
  await dialog.waitFor({ state: 'hidden' })
  const changed = await detail(review)
  assert.deepEqual(changed.writing_plan.sections['1:b1'].sourceIds, [sql.sourceId])
  assert.equal(changed.bodies.length, 0)
  await button('문서 작성 계획').click()
  await alternate.uncheck()
  await button('계획 저장').click()
  await dialog.waitFor({ state: 'hidden' })
  assert.deepEqual((await request('POST', 'documents/' + review + '/writing-plan')).sections['1:b1'].sourceIds, [])
  await page.goBack()
  await button('문서 만들기').click()
  await page.getByText('지원회사와 소재 선택', { exact: true }).click()
  await page.getByText('지원회사 공고로 소재 찾기', { exact: true }).click()
  await page.locator('.document-materials details').getByRole('button', { name: '정산 회사 선택' }).click()
  const matched = await savedId('계획 먼저 검토')
  await selected.first().waitFor()
  const matchedDetail = await detail(matched)
  const materials = matchedDetail.pages[0].blocks[0].materials
  assert.deepEqual(matchedDetail.pages[0].blocks[1].materials.source_ids, [])
  await dialog.getByText(/공고 일치 AWS/).waitFor()
  assert.equal(materials.company_id, company.sourceId)
  assert.deepEqual(materials.recommended_ids, [aws.sourceId])
  assert.equal(await alternate.count(), 0)
  console.log('REVIEW', review, changed.writing_plan.sections['1:b1'].sourceIds, 'COMPANY', matched, materials)
})

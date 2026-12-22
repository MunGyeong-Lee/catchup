const assert = require('node:assert/strict')
const { test } = require('node:test')
const { loginFixture, testApi } = require('./account.cjs')
const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM } = process.env

// Isolated Spring backend with a deterministic posting and generation provider.
test('matches posting facts, preserves manual choices and isolates company changes', {
  skip: process.env.CATCHUP_MATCH_FIXTURE !== '1',
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  t.after(() => browser.close())
  const page = await browser.newPage()
  page.setDefaultTimeout(10000)
  await loginFixture(page)
  const api = testApi(page)
  async function request(method, path, data) {
    const response = await api.fetch(path, { method, data })
    const payload = await response.json()
    assert.ok(response.ok(), JSON.stringify(payload))
    return payload.response
  }
  const create = data => request('POST', '/api/sources', data)
  const manual = await create({ source_type: 'EXPERIENCE', name: '수동 경험', title: '수동 경험', contribution: '프로젝트 관리' })
  const cert = await create({ source_type: 'CERTIFICATION', name: '클라우드 자격증', certificate_name: 'AWS', issued_on: '2025-06-21' })
  const fact = await create({ source_type: 'EXPERIENCE', name: '정산 프로젝트', title: '정산', contribution: '정산 배치 재처리' })
  const company = await create({ source_type: 'TARGET_COMPANY', name: '정산 회사', company_name: '정산 회사',
    job_title: '백엔드', content: '정산 배치 재처리 필수', job_description: 'AWS 모니터링 우대' })
  for (const name of ['항공', '미연결', '한도', '오류']) {
    await create({ source_type: 'TARGET_COMPANY', name, company_name: name, content: name })
  }
  const title = '공고 추천 검증'
  const template = await request('POST', '/api/templates', { title, document_type: 'RESUME',
    structure: { pages: [{ orientation: 'PORTRAIT', blocks: [{ id: 1, type: 'TEXT', title: '경력',
      placement: { row: 1, column: 1, column_span: 12, row_span: 1 } }] }] } })
  const guide = await request('POST', '/api/documents', { title, guid_type: 'RESUME', template_id: template.template_id,
    pages: [{ page_number: 1, blocks: [{ block_id: 1 }] }] })
  const path = '/api/documents/' + guide.guid_id
  const button = name => page.getByRole('button', { name, exact: true })
  await page.goto(CATCHUP_BROWSER_URL)
  await button('가이드 목록').click()
  await button(title).click()
  await button('수동 경험 선택').click()
  const panel = page.locator('details').filter({ has: page.getByText('지원회사 공고로 소재 찾기', { exact: true }) }).last()
  await panel.locator('summary').click()
  const choose = name => panel.getByRole('button', { name: name + ' 선택', exact: true }).click()
  const analyze = () => button('공고 분석 및 소재 추천').click()
  await choose('정산 회사')
  await analyze()
  await panel.getByText('정산 배치 재처리', { exact: true }).waitFor()
  assert.match(await panel.innerText(), /AWS 모니터링/)
  assert.equal(await button('추천 선택').count(), 2)
  await button('추천 선택').first().click()
  await button('추천 제외').first().click()
  await button('추천 선택').click()
  if (process.env.CATCHUP_MATCH_SCREENSHOT) await panel.screenshot({ path: process.env.CATCHUP_MATCH_SCREENSHOT })
  const [saved] = await Promise.all([
    page.waitForResponse(response => response.url().endsWith(path) && response.request().method() === 'PUT'),
    button('가이드 저장').click(),
  ])
  assert.ok(saved.ok(), await saved.text())
  const materials = (await request('GET', path)).pages[0].blocks[0].materials
  assert.deepEqual(materials.source_ids, [manual.sourceId, cert.sourceId])
  assert.deepEqual(materials.recommended_ids, [cert.sourceId])
  assert.deepEqual(materials.excluded_source_ids, [fact.sourceId])
  assert.equal(materials.company_id, company.sourceId)
  await page.reload()
  await analyze()
  await panel.getByText('추천에서 제외됨').waitFor()
  await choose('항공')
  await analyze()
  await panel.getByText(/일치하는 소재가 없어요/).waitFor()
  assert.doesNotMatch(await panel.innerText(), /정산 배치 재처리|AWS 모니터링/)
  await button('선택한 수동 경험 해제').waitFor()
  assert.equal(await button('선택한 클라우드 자격증 해제').count(), 0)
  const failures = { 미연결: [404, 'ChatGPT 연결이 없어요'], 한도: [429, '사용 한도'], 오류: [502, '공고를 분석하지 못했어요'] }
  for (const [name, [status, message]] of Object.entries(failures)) {
    await choose(name)
    const isAnalysis = response => response.url().includes('/job-matches/')
    const [failed] = await Promise.all([page.waitForResponse(isAnalysis), analyze()])
    assert.equal(failed.status(), status)
    await button('공고 분석 다시 시도').waitFor()
    assert.ok((await panel.innerText()).includes(message))
    await page.getByLabel('직접 입력 소재').fill('수동 작성 ' + name)
    const [retried] = await Promise.all([page.waitForResponse(isAnalysis), button('공고 분석 다시 시도').click()])
    assert.equal(retried.status(), status)
    assert.equal(await page.getByLabel('직접 입력 소재').inputValue(), '수동 작성 ' + name)
  }
  const receipt = await request('POST', path + '/generation-jobs', { scope: 'ALL' })
  for (let attempt = 0; attempt < 40; attempt++) {
    const job = await request('GET', '/api/generation-jobs/' + receipt.job_id)
    if (job.result) {
      assert.deepEqual(job.result.drafts[0].source_ids, [cert.sourceId])
      return
    }
    assert.notEqual(job.status, 'FAILED', JSON.stringify(job.failure))
    await new Promise(resolve => setTimeout(resolve, 100))
  }
  assert.fail('생성 결과 대기 시간 초과')
})

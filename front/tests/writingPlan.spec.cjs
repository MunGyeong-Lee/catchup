const assert = require('node:assert/strict')
const { test } = require('node:test')
const { loginFixture, testApi } = require('./account.cjs')
const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM } = process.env

// Isolated Spring backend with a deterministic plan provider.
test('reviews a plan without editing bodies or design', {
  skip: process.env.CATCHUP_PLAN_FIXTURE !== '1',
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
  const reference = await create({ source_type: 'REFERENCE', name: '참고 문체', content: '타인의 이력 원문' })
  await request('PUT', '/api/sources/' + reference.sourceId + '/analysis',
    { style: '간결한 문장', layout: '한 단', sequence: '요약부터', size: '10pt', color: '검정' })
  const title = '계획 검토'
  const template = await request('POST', '/api/templates', { title, document_type: 'RESUME',
    structure: { pages: [{ orientation: 'PORTRAIT', blocks: [1, 2, 3].map(id => ({ id, type: 'TEXT', title: '역량 ' + id,
      placement: { row: id, column: 1, column_span: 12, row_span: 1 } })) }] } })
  const createDocument = async name => {
    const guide = await request('POST', '/api/documents', { title: name, guid_type: 'RESUME', template_id: template.template_id,
      writing_settings: { b1: { references: [reference.sourceId], tone: '명료하게' }, b3: { ai: false } },
      pages: [{ page_number: 1, blocks: [1, 2, 3].map(block_id => ({ block_id, materials: {
        company_id: company.sourceId, source_ids: [manual.sourceId, cert.sourceId],
        recommended_ids: [cert.sourceId], excluded_source_ids: [fact.sourceId],
      } })) }] })
    return '/api/documents/' + guide.guid_id
  }
  const path = await createDocument(title)
  const planPath = path + '/writing-plan'
  const button = name => page.getByRole('button', { name, exact: true })
  const open = async () => {
    await button('문서 작성 계획').click()
    await page.getByLabel('전체 흐름').waitFor()
  }
  const detail = () => request('GET', path)
  const other = await browser.newPage()
  await loginFixture(other)
  for (const method of ['GET', 'POST']) assert.equal((await testApi(other).fetch(planPath, { method })).status(), 404)
  const foreign = await testApi(other).post('/api/sources', { data: {
    source_type: 'EXPERIENCE', name: '타 계정', title: '타 계정', contribution: '외부 자료',
  } })
  const foreignId = (await foreign.json()).response.sourceId
  const initial = await detail()
  await page.goto(CATCHUP_BROWSER_URL)
  await button('가이드 목록').click()
  await button(title).click()
  const body = page.getByRole('textbox', { name: '본문', exact: true })
  await body.waitFor()
  assert.equal(await body.inputValue(), '')
  await open()
  await button('AI 계획 제안').click()
  await button('현재 계획을 제안으로 교체').click()
  assert.equal(await page.getByRole('dialog').getByLabel('문체', { exact: true }).first().inputValue(), '명료하게')
  assert.equal(await page.getByLabel('작성 방향', { exact: true }).count(), 2)
  assert.equal(await page.getByLabel('수동 경험', { exact: true }).first().isChecked(), true)
  assert.equal(await page.getByLabel('클라우드 자격증', { exact: true }).last().isChecked(), true)
  assert.deepEqual(await detail(), initial)
  const direction = page.getByLabel('작성 방향', { exact: true }).first()
  await direction.fill('사용자 지정 방향')
  if (process.env.CATCHUP_PLAN_SCREENSHOT) await page.getByRole('dialog').screenshot({ path: process.env.CATCHUP_PLAN_SCREENSHOT })
  const save = async () => {
    await button('계획 저장').click()
    await page.getByRole('dialog').waitFor({ state: 'hidden' })
  }
  await save()
  const planned = await detail()
  assert.deepEqual(planned.template_structure, initial.template_structure)
  assert.deepEqual(planned.bodies, initial.bodies)
  assert.equal(planned.writing_plan.sections['1:b1'].direction, '사용자 지정 방향')
  assert.equal(await body.inputValue(), '')
  const invalid = { ...planned.writing_plan, expectedUpdatedAt: planned.updated_at }
  assert.equal((await testApi(other).put(planPath, { data: invalid })).status(), 404)
  for (const id of [fact.sourceId, foreignId, reference.sourceId]) {
    invalid.sections['1:b1'].sourceIds = [id]
    assert.equal((await api.put(planPath, { data: invalid })).status(), 400)
  }
  await body.fill('직접 쓴 본문')
  await button('가이드 저장').click()
  await button('문서 작성 계획').click()
  assert.equal(await direction.inputValue(), '사용자 지정 방향')
  const existing = await detail()
  assert.equal(existing.bodies[0].content, '직접 쓴 본문')
  let release
  const gate = new Promise(resolve => { release = resolve })
  await page.route('**/writing-plan', async route => {
    if (route.request().method() !== 'POST') return route.continue()
    const response = await route.fetch()
    await gate
    await route.fulfill({ response }).catch(() => {})
  })
  const pending = page.waitForRequest(req => req.method() === 'POST' && req.url().endsWith(planPath))
  await button('AI 계획 제안').click()
  await pending
  await direction.fill('생성 중 편집')
  release()
  await page.unrouteAll({ behavior: 'wait' })
  assert.equal(await direction.inputValue(), '생성 중 편집')
  await save()
  const final = await detail()
  assert.deepEqual(final.template_structure, existing.template_structure)
  assert.deepEqual(final.bodies, existing.bodies)
  assert.equal(await body.inputValue(), '직접 쓴 본문')
  assert.equal(final.writing_plan.sections['1:b1'].direction, '생성 중 편집')
  await open()
  assert.equal(await direction.inputValue(), '생성 중 편집')
  await button('AI 계획 제안').click()
  await button('제안 닫기').click()
  assert.equal(await direction.inputValue(), '생성 중 편집')
  await page.getByRole('dialog').getByRole('button', { name: '닫기', exact: true }).click()
  const letter = await request('POST', '/api/templates', {
    title, document_type: 'COVER_LETTER', structure: { pages: [{ heading_id: 7, paragraph_ids: [1, 2] }] },
  })
  const guide = await request('POST', '/api/documents', {
    title, guid_type: 'COVER_LETTER', template_id: letter.template_id,
    pages: [{ page_number: 1, question: '담당한 역할', materials: { source_ids: [manual.sourceId, reference.sourceId] },
      paragraphs: [{ paragraph_id: 1, guidelines: '행동' }, { paragraph_id: 2, guidelines: '성과' }] }],
  })
  const letterUrl = '/api/documents/' + guide.guid_id + '/writing-plan'
  const letterPlan = await request('POST', letterUrl)
  assert.deepEqual(letterPlan.sections['1:p1'].sourceIds, [manual.sourceId])
  assert.deepEqual(letterPlan.sections['1:p2'].sourceIds, [])
  assert.match(letterPlan.sections['1:p2'].missing, /소재/)
  await request('PUT', letterUrl, { expectedUpdatedAt: letterPlan.updatedAt, flow: letterPlan.flow, sections: letterPlan.sections })
  assert.deepEqual((await request('GET', letterUrl)).sections, letterPlan.sections)
  // The fixture proposes action and outcome for the same experience, then cites each field separately.
  const contribution = '주문 처리 중복 조회 제거'
  const outcome = '응답 시간 30% 단축'
  const experience = await create({ source_type: 'EXPERIENCE', name: '주문 개선', title: '주문 처리', contribution, outcome })
  const linked = await request('POST', '/api/documents', {
    title: '연속성 검증', guid_type: 'COVER_LETTER', template_id: letter.template_id,
    pages: [{ page_number: 1, question: '연속성 검증', materials: { source_ids: [experience.sourceId] },
      paragraphs: [{ paragraph_id: 1, guidelines: '행동' }, { paragraph_id: 2, guidelines: '성과' }] }],
  })
  const linkedPath = '/api/documents/' + linked.guid_id
  const linkedPlan = linkedPath + '/writing-plan'
  const proposal = await request('POST', linkedPlan)
  assert.deepEqual(Object.values(proposal.sections).map(item => item.direction), ['해결 과정 설명', '성과와 근거 제시'])
  for (const section of Object.values(proposal.sections)) assert.deepEqual(section.sourceIds, [experience.sourceId])
  await request('PUT', linkedPlan, { expectedUpdatedAt: proposal.updatedAt, flow: proposal.flow, sections: proposal.sections })
  assert.deepEqual((await request('GET', linkedPlan)).sections, proposal.sections)
  const receipt = await request('POST', linkedPath + '/generation-jobs', { scope: 'ALL' })
  const jobPath = '/api/generation-jobs/' + receipt.job_id
  for (let attempt = 0; attempt < 50; attempt++) {
    const job = await request('GET', jobPath)
    if (job.result) break
    assert.notEqual(job.status, 'FAILED', JSON.stringify(job.failure))
    await new Promise(resolve => setTimeout(resolve, 100))
  }
  const job = await request('GET', jobPath)
  const expected = ['저는 주문 처리 과정에서 중복 조회를 없앴습니다.', '그 결과 응답 시간을 30% 줄였습니다.']
  assert.deepEqual(job.result.drafts.map(item => item.content), expected)
  assert.deepEqual(job.result.drafts.map(item => item.source_facts[experience.sourceId]), [contribution, outcome])
  for (const draft of job.result.drafts) assert.deepEqual(draft.source_ids, [experience.sourceId])
  assert.deepEqual((await request('GET', linkedPath)).bodies.map(item => item.content), expected)
  const cleared = await request('GET', linkedPlan)
  cleared.sections['1:p2'].sourceIds = []
  await request('PUT', linkedPlan, { expectedUpdatedAt: cleared.updatedAt, flow: cleared.flow, sections: cleared.sections })
  assert.deepEqual((await request('POST', linkedPlan)).sections['1:p2'].sourceIds, [])
  console.log('Verified linked paragraphs', linkedPath, job.result.drafts.map(item => item.source_facts))
  for (const [name, status] of [['미연결', 404], ['한도', 429]]) {
    const failed = await createDocument(name)
    const url = failed + '/writing-plan'
    await button('← 가이드 상세 닫기').click()
    await button(name).click()
    await open()
    await page.getByLabel('전체 흐름').fill(name)
    for (const label of ['AI 계획 제안', '계획 다시 시도']) {
      const [failure] = await Promise.all([
        page.waitForResponse(response => response.url().endsWith(url) && response.request().method() === 'POST'),
        button(label).click(),
      ])
      assert.equal(failure.status(), status)
      await page.getByRole('dialog').getByRole('alert').waitFor()
      assert.equal(await page.getByLabel('전체 흐름').inputValue(), name)
    }
    await save()
    assert.equal((await request('GET', url)).flow, name)
  }
  await request('POST', path + '/generation-jobs', { scope: 'SELECTED', targets: [{ page_number: 1, block_id: 2 }] })
  console.log('Verified document', path)
})

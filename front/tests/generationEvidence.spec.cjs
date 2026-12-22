const assert = require('node:assert/strict')
const { test } = require('node:test')
const { loginFixture, testApi } = require('./account.cjs')
const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM } = process.env

// Isolated backend only. The provider returns one selected key plus unsupported claims.
test('reviews only verified sources after reloading a completed job', {
  skip: process.env.CATCHUP_EVIDENCE_FIXTURE !== '1',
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
  const fact = await request('POST', '/api/sources', {
    source_type: 'CERTIFICATION', name: '본인 자격증', certificate_name: 'SQLD', issued_on: '2024-06-21',
  })
  const reference = await request('POST', '/api/sources', {
    source_type: 'REFERENCE', name: '예시', content: '정보처리기사 ADsP SQLD 2024.09.20 외부회사 React 80%',
    reference_scopes: ['WRITING_STYLE'],
  })
  const title = '자격증 검증'
  const template = await request('POST', '/api/templates', {
    title, document_type: 'RESUME', structure: { pages: [{ orientation: 'PORTRAIT',
      blocks: [1, 2].map(id => ({ id, type: 'TEXT', title: id === 1 ? '자격증' : '경력',
        placement: { row: id, column: 1, column_span: 12, row_span: 1 } })) }] },
  })
  const guide = await request('POST', '/api/documents', {
    title, guid_type: 'RESUME', template_id: template.template_id,
    pages: [{ page_number: 1, blocks: [
      { block_id: 1, materials: { source_ids: [fact.sourceId, reference.sourceId] } },
      { block_id: 2, materials: { source_ids: [reference.sourceId] } },
    ] }],
  })
  const path = '/api/documents/' + guide.guid_id
  const receipt = await request('POST', path + '/generation-jobs', { scope: 'ALL' })
  await page.goto(CATCHUP_BROWSER_URL)
  const button = name => page.getByRole('button', { name, exact: true })
  await button('AI 생성 작업').click()
  await button('생성 근거 확인').click()
  const dialog = page.getByRole('dialog', { name: '생성 근거 확인' })
  await dialog.locator('li > p').filter({ hasText: 'SQLD 2024.06.21' }).waitFor()
  assert.match(await dialog.innerText(), /근거가 부족한 항목은 생략/)
  assert.doesNotMatch(await dialog.innerText(), /정보처리기사|ADsP|09\.20|외부회사|React|80%/)
  await page.reload()
  await button('생성 근거 확인').click()
  await dialog.getByText('사용한 소스 #' + fact.sourceId).click()
  await dialog.locator('details').getByText('SQLD 2024.06.21').waitFor()
  if (process.env.CATCHUP_EVIDENCE_SCREENSHOT) await page.screenshot({ path: process.env.CATCHUP_EVIDENCE_SCREENSHOT })
  const job = await request('GET', '/api/generation-jobs/' + receipt.job_id)
  assert.deepEqual(job.result.drafts.map(draft => draft.source_ids), [[fact.sourceId], []])
  assert.deepEqual(job.result.drafts.map(draft => draft.content), ['SQLD 2024.06.21', ''])
  assert.ok(job.result.drafts.every(draft => draft.omitted))
  assert.match(JSON.stringify(await request('GET', path)), /SQLD 2024\.06\.21/)
  await button('가이드에서 소재 확인').click()
  await button('← 가이드 상세 닫기').waitFor()
  await button('← 가이드 상세 닫기').click()
  const current = await request('GET', path)
  await request('PATCH', path + '/bodies', {
    expected_updated_at: current.updated_at, guid_type: 'RESUME',
    bodies: [{ page_number: 1, block_id: 2, content: '직접 작성한 기존 본문' }],
  })
  const before = await request('GET', path)
  const omitted = await request('POST', path + '/generation-jobs', {
    scope: 'SELECTED', regeneration_mode: 'BODY', targets: [{ page_number: 1, block_id: 2 }],
  })
  await page.reload()
  const row = page.locator(`[data-job-id="${omitted.job_id}"]`)
  await row.getByText('미반영', { exact: true }).waitFor()
  await row.getByRole('button', { name: '생성 근거 확인' }).click()
  await dialog.getByText(/초안을 반영하지 않았어요/).waitFor()
  const untouched = await request('GET', path)
  assert.deepEqual(untouched.bodies, before.bodies)
  assert.equal(untouched.updated_at, before.updated_at)
  if (process.env.CATCHUP_EVIDENCE_SCREENSHOT) {
    await page.screenshot({ path: process.env.CATCHUP_EVIDENCE_SCREENSHOT.replace('.png', '-omitted.png') })
  }
})

// The mock returns cited paraphrases and fabricated sentences with the same valid key.
test('preserves two linked paragraphs and their evidence after reopening the job', {
  skip: process.env.CATCHUP_EVIDENCE_FIXTURE !== '1',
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
  const contribution = '주문 처리 중복 조회 제거 후 응답 시간 30% 단축'
  const source = await request('POST', '/api/sources', {
    source_type: 'EXPERIENCE', name: '주문 개선', title: '주문 처리', contribution,
  })
  const reference = await request('POST', '/api/sources', {
    source_type: 'REFERENCE', name: '문체 예시', content: '한빛전자에서 React를 사용해 응답 시간을 80% 줄였습니다.',
    reference_scopes: ['WRITING_STYLE'],
  })
  const title = '자기소개서 문장 검증'
  const template = await request('POST', '/api/templates', {
    title, document_type: 'COVER_LETTER', structure: { pages: [{ heading_id: 1, paragraph_ids: [1, 2] }] },
  })
  const guide = await request('POST', '/api/documents', {
    title, guid_type: 'COVER_LETTER', template_id: template.template_id,
    pages: [{ page_number: 1, question: '처리 시간을 줄인 경험을 알려 주세요.',
      materials: { source_ids: [source.sourceId, reference.sourceId] },
      paragraphs: [{ paragraph_id: 1, guidelines: '행동' }, { paragraph_id: 2, guidelines: '성과' }] }],
  })
  const path = '/api/documents/' + guide.guid_id
  const receipt = await request('POST', path + '/generation-jobs', { scope: 'ALL' })
  const expected = ['저는 주문 처리 과정에서 중복 조회를 없앴습니다.', '그 결과 응답 시간을 30% 줄였습니다.']
  await page.goto(CATCHUP_BROWSER_URL)
  const button = name => page.getByRole('button', { name, exact: true })
  await button('AI 생성 작업').click()
  await button('생성 근거 확인').click()
  const dialog = page.getByRole('dialog', { name: '생성 근거 확인' })
  await dialog.getByText(expected[0], { exact: true }).waitFor()
  await page.reload()
  await button('생성 근거 확인').click()
  for (const sentence of expected) await dialog.getByText(sentence, { exact: true }).waitFor()
  for (const summary of await dialog.locator('summary').all()) await summary.click()
  assert.doesNotMatch(await dialog.innerText(), /한빛전자|React|80%/)
  if (process.env.CATCHUP_EVIDENCE_SCREENSHOT) {
    await page.screenshot({ path: process.env.CATCHUP_EVIDENCE_SCREENSHOT.replace('.png', '-letter.png') })
  }
  const job = await request('GET', '/api/generation-jobs/' + receipt.job_id)
  assert.deepEqual(job.result.drafts.map(draft => draft.content), expected)
  for (const draft of job.result.drafts) {
    assert.deepEqual(draft.source_ids, [source.sourceId])
    assert.equal(draft.source_facts[source.sourceId], contribution)
    assert.equal(draft.omitted, true)
  }
  const saved = await request('GET', path)
  assert.deepEqual(saved.bodies.map(body => body.content), expected)
})

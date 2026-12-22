const assert = require('node:assert/strict')
const { test } = require('node:test')
const { loginFixture, testApi } = require('./account.cjs')
const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM } = process.env

// The isolated Spring provider returns an unselected certificate for every 품질 반복 request.
test('shows the affected position after two failed corrections and preserves the original', {
  skip: process.env.CATCHUP_QUALITY_FIXTURE !== '1', timeout: 30000,
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  t.after(() => browser.close())
  const page = await browser.newPage()
  page.setDefaultTimeout(10000)
  await loginFixture(page)
  const api = testApi(page)
  async function request(method, path, data) {
    const response = await api.fetch('/api/' + path, { method, data })
    const payload = await response.json()
    assert.ok(response.ok(), JSON.stringify(payload))
    return payload.response
  }
  const fact = await request('POST', 'sources', {
    source_type: 'CERTIFICATION', name: '자격증', certificate_name: 'SQLD', issued_on: '2024-06-21',
  })
  const title = '품질 반복'
  const template = await request('POST', 'templates', {
    title, document_type: 'RESUME', structure: { pages: [{ orientation: 'PORTRAIT',
      blocks: [1, 2].map(id => ({ id, type: 'TEXT', title: '자격증 ' + id,
        placement: { row: id, column: 1, column_span: 12, row_span: 1 } })) }] },
  })
  const guide = await request('POST', 'documents', {
    title, guid_type: 'RESUME', template_id: template.template_id,
    pages: [{ page_number: 1, blocks: [1, 2].map(id => ({
      block_id: id, materials: { source_ids: [fact.sourceId] },
    })) }],
  })
  const path = 'documents/' + guide.guid_id
  const initial = await request('GET', path)
  await request('PATCH', path + '/bodies', {
    expected_updated_at: initial.updated_at, guid_type: 'RESUME',
    bodies: [1, 2].map(id => ({ page_number: 1, block_id: id, content: '직접 작성한 본문 ' + id })),
  })
  const before = await request('GET', path)
  const receipt = await request('POST', path + '/generation-jobs', {
    scope: 'SELECTED', regeneration_mode: 'BODY', targets: [{ page_number: 1, block_id: 2 }],
  })
  await page.goto(CATCHUP_BROWSER_URL)
  await page.getByRole('button', { name: 'AI 생성 작업' }).click()
  await page.locator('[data-job-id="' + receipt.job_id + '"]').getByText('생성 근거 확인').click()
  const report = page.getByRole('region', { name: '생성 품질 검사' })
  await report.getByText(/자동 보정 2회 한도/).waitFor()
  assert.match(await report.innerText(), /1페이지 블록 2/)
  assert.match(await report.innerText(), /근거 불일치/)
  assert.match(await report.innerText(), /직접 편집/)
  const job = await request('GET', 'generation-jobs/' + receipt.job_id)
  assert.equal(job.result.application_status, 'OMITTED')
  assert.deepEqual(job.quality.map(item => item.attempts), [2])
  assert.deepEqual(job.quality[0].target, { page_number: 1, block_id: 2 })
  assert.doesNotMatch(JSON.stringify(job), /999999:certificate/)
  assert.deepEqual(await request('GET', path), before)
  if (process.env.CATCHUP_QUALITY_SCREENSHOT) await page.screenshot({ path: process.env.CATCHUP_QUALITY_SCREENSHOT })
})

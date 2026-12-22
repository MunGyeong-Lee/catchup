const assert = require('node:assert/strict')
const { test } = require('node:test')
const { writeFile } = require('node:fs/promises')
const { join } = require('node:path')
const { loginFixture, testApi } = require('./account.cjs')
const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM, CATCHUP_EXPORT_ARTIFACTS } = process.env

// The isolated Spring fixture returns an oversized grounded project and a short certificate.
test('moves an overflowing block once, regenerates at its destination and restores the original version', {
  skip: process.env.CATCHUP_LAYOUT_QUALITY_FIXTURE !== '1', timeout: 90000,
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
  async function complete(response, expected = 'APPLIED') {
    const id = (await response.json()).response.job_id
    for (let attempt = 0; attempt < 100; attempt++) {
      const job = await request('generation-jobs/' + id)
      if (job.result || job.status === 'FAILED') {
        assert.equal(job.result?.application_status ?? job.status, expected, JSON.stringify(job))
        return job
      }
      await new Promise(resolve => setTimeout(resolve, 100))
    }
    assert.fail('Generation timed out')
  }
  await page.goto(CATCHUP_BROWSER_URL)
  await button('내 문서').click()
  await button('문서 만들기').click()
  await page.getByLabel('작성 요청 (선택)').fill('정산 설계 배치 검증')
  await button('고급 설정').click()
  const resize = page.getByLabel('잘리는 블록의 크기와 위치 조정 허용')
  const append = page.getByLabel('빈 공간이 부족하면 새 페이지로 이동 허용')
  assert.equal(await resize.isChecked(), false)
  assert.equal(await append.isDisabled(), true)
  await resize.check()
  await append.check()
  const [draft, receipt] = await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/documents/drafts')), accepted(), button('바로 생성').click(),
  ])
  assert.deepEqual(receipt.request().postDataJSON(), {
    scope: 'ALL', allow_layout_adjustment: true, allow_page_addition: true,
  })
  const path = 'documents/' + (await draft.json()).response.guid_id
  const job = await complete(receipt)
  const detail = await request(path)
  assert.equal(detail.template_structure.pages.length, 2, JSON.stringify(job.quality))
  assert.deepEqual(detail.template_structure.pages.map(p => p.blocks.map(b => b.id)), [[2], [1]])
  assert.deepEqual(detail.pages.map(p => p.blocks.map(b => b.block_id)), [[2], [1]])
  assert.deepEqual(job.targets[0], { page_number: 1, block_id: 1 })
  assert.deepEqual(job.result.drafts[0].target, { page_number: 2, block_id: 1 })
  assert.deepEqual(job.quality[0].target, job.result.drafts[0].target)
  assert.ok(job.quality[0].detected.some(reason => reason.startsWith('잘림')))
  assert.equal(job.quality[0].attempts, 1)
  assert.deepEqual(job.quality[0].remaining, [])
  assert.deepEqual(job.result.drafts[0].source_ids, detail.pages[1].blocks[0].materials.source_ids)
  assert.deepEqual(Object.keys(detail.writing_plan.sections).sort(), ['1:b2', '2:b1'])
  assert.equal(detail.template_structure.pages[1].design.blocks[1].overflowLines, 0)
  assert.equal(detail.bodies.find(body => body.page_number === 2).content, job.result.drafts[0].content)
  const locked = detail.template_structure.pages[0]
  await button('이력서').click()
  const [preview] = await Promise.all([page.waitForResponse(r => r.url().endsWith(path + '/export')),
    button('완성본 미리보기').click()])
  assert.equal(preview.status(), 200)
  assert.equal(preview.headers()['x-document-overflow'], undefined)
  await button('편집으로 돌아가기').click()
  if (CATCHUP_EXPORT_ARTIFACTS) {
    await writeFile(join(CATCHUP_EXPORT_ARTIFACTS, 'moved-preview.pdf'), await preview.body())
    await writeFile(join(CATCHUP_EXPORT_ARTIFACTS, 'moved.json'), JSON.stringify({ job, detail }, null, 2))
  }
  for (const format of ['PDF', 'DOCX']) {
    const file = await api.fetch('/api/' + path + '/download?format=' + format, {})
    assert.equal(file.status(), 200)
    if (CATCHUP_EXPORT_ARTIFACTS) await writeFile(join(CATCHUP_EXPORT_ARTIFACTS, 'moved.' + format.toLowerCase()), await file.body())
  }
  await button('AI 재생성').click()
  const dialog = page.getByRole('dialog', { name: 'AI 재생성' })
  assert.equal(await dialog.getByLabel('잘리는 블록의 크기와 위치 조정 허용').count(), 0)
  await dialog.getByRole('radio', { name: '블록만' }).check()
  await dialog.getByLabel('잘리는 블록의 크기와 위치 조정 허용').check()
  await dialog.getByRole('checkbox', { name: /2페이지 · 프로젝트/ }).check()
  const [again] = await Promise.all([accepted(), button('재생성 시작').click()])
  assert.deepEqual(again.request().postDataJSON().targets, [{ page_number: 2, block_id: 1 }])
  assert.equal(again.request().postDataJSON().allow_layout_adjustment, true)
  assert.equal(again.request().postDataJSON().allow_page_addition, undefined)
  await complete(again)
  const regenerated = await request(path)
  assert.deepEqual(regenerated.template_structure.pages[0], locked)
  assert.deepEqual(regenerated.writing_plan, detail.writing_plan)
  assert.deepEqual(regenerated.writing_settings, detail.writing_settings)
  const versions = await request(path + '/versions?page_number=1&page_size=10')
  const previous = versions.items.find(item => item.reason === 'MANUAL')
  await request(path + '/versions/' + previous.version_id + '/restore', { expected_updated_at: regenerated.updated_at })
  const restored = await request(path)
  assert.equal(restored.template_structure.pages.length, 1)
  assert.deepEqual(restored.template_structure.pages[0].blocks.map(b => b.id), [1, 2])
  assert.deepEqual(Object.keys(restored.writing_plan.sections).sort(), ['1:b1', '1:b2'])
  assert.deepEqual(restored.writing_settings, detail.writing_settings)
  assert.deepEqual(restored.bodies, [])
  const selected = { scope: 'SELECTED', targets: [{ page_number: 1, block_id: 1 }], allow_layout_adjustment: true }
  const submit = data => api.post('/api/' + path + '/generation-jobs', { data })
  const denied = await complete(await submit(selected), 'FAILED')
  assert.equal(denied.quality[0].attempts, 2)
  assert.ok(denied.quality[0].remaining.some(reason => reason.includes('새 페이지 추가를 허용')))
  assert.deepEqual(await request(path), restored)
  const selectedJob = await complete(await submit({ ...selected, allow_page_addition: true }))
  assert.deepEqual(selectedJob.result.drafts[0].target, { page_number: 2, block_id: 1 })
  const moved = await request(path)
  assert.deepEqual(moved.template_structure.pages[0].design.blocks[2], restored.template_structure.pages[0].design.blocks[2])
  const invalid = await submit({ scope: 'SELECTED', regeneration_mode: 'BODY', allow_layout_adjustment: true,
    targets: [{ page_number: 2, block_id: 1, area_ids: ['body'] }] })
  assert.equal(invalid.status(), 400)
})

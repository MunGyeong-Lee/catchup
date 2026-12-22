const { test } = require('node:test')
const assert = require('node:assert/strict')
const { randomUUID } = require('node:crypto')
const { loginFixture, testApi } = require('./account.cjs')

const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM, CATCHUP_CLARIFICATION_FIXTURE } = process.env
const skip = CATCHUP_CLARIFICATION_FIXTURE !== '1'

// Disposable Spring, object store and provider. Width 502 returns a search project.
// The provider selects the contribution, then the supplied outcome. 한도초과 triggers
// a quota failure and disconnects just that account for its next explicit request.
for (const extracted of [false, true]) test(`${extracted ? '추출' : '직접'} 소스의 선택 보완과 원본 보호`, { skip }, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  t.after(() => browser.close())
  const page = await browser.newPage({ baseURL: CATCHUP_BROWSER_URL })
  page.setDefaultTimeout(7000)
  await loginFixture(page)
  await page.goto('/')
  const api = testApi(page)
  const button = name => page.getByRole('button', { name, exact: true })
  async function request(method, path, data) {
    const response = await api.fetch(path, { method, data })
    const body = await response.json()
    assert.ok(response.ok(), JSON.stringify(body))
    return body.response
  }
  const source = { source_type: 'EXPERIENCE', name: '검색', title: '검색 API', contribution: '검색 구현', organization: '팀' }
  if (extracted) {
    await button('소스 등록').click()
    await button('문서에서 등록').click()
    const image = await page.evaluate(() => {
      const canvas = document.createElement('canvas')
      canvas.width = 502
      canvas.getContext('2d').fillText('검색 API 구현', 10, 50)
      return canvas.toDataURL().split(',')[1]
    })
    await page.locator('input[type=file]').setInputFiles({
      name: '검색.png', mimeType: 'image/png', buffer: Buffer.from(image, 'base64'),
    })
    await button('정보 추출하기').click()
    await page.getByLabel('1. 경험 등록').check()
    await button('선택 등록 (1)').click()
    await button('소스 등록').waitFor()
  } else {
    const multipart = new FormData()
    multipart.append('source', new Blob([JSON.stringify(source)], { type: 'application/json' }), 'source.json')
    multipart.append('requestId', randomUUID())
    multipart.append('files', new Blob(['%PDF-1.7\nEvidence'], { type: 'application/pdf' }), 'retain.pdf')
    const response = await api.post('/api/sources', { multipart })
    assert.equal(response.status(), 201, await response.text())
  }
  const { sourceId } = (await request('GET', '/api/sources?page_number=1&page_size=10')).items[0]
  const sourcePath = '/api/sources/' + sourceId
  const original = await request('GET', sourcePath)
  const template = await request('POST', '/api/templates', {
    title: '경험', document_type: 'RESUME', structure: { pages: [{ orientation: 'PORTRAIT',
      blocks: [{ id: 1, type: 'TEXT', title: '검색 경험',
        placement: { row: 1, column: 1, column_span: 12, row_span: 4 } }] }] },
  })
  async function documentPath(title) {
    const guide = await request('POST', '/api/documents', {
      title, guid_type: 'RESUME', template_id: template.template_id,
      pages: [{ page_number: 1, blocks: [{ block_id: 1, materials: { source_ids: [sourceId] } }] }],
    })
    return '/api/documents/' + guide.guid_id
  }
  const path = await documentPath('검색')
  const jobs = path + '/generation-jobs'
  const lookup = id => request('GET', '/api/generation-jobs/' + id)
  async function result(id) {
    for (let index = 0; index < 100; index++) {
      const job = await lookup(id)
      if (job.status === 'SUCCEEDED') return job
      assert.notEqual(job.status, 'FAILED', JSON.stringify(job))
      await page.waitForTimeout(100)
    }
    assert.fail('생성 시간 초과')
  }
  const initial = await result((await request('POST', jobs, { scope: 'ALL' })).job_id)
  const draft = initial.result.drafts[0]
  assert.equal(draft.content, '검색 구현', JSON.stringify(initial))
  assert.deepEqual(draft.questions[0].fields, ['startMonth', 'endMonth', 'outcome', 'technologies'])
  const before = await request('GET', path)
  await button('AI 생성 작업').click()
  const open = async id => {
    await page.reload()
    await page.locator(`[data-job-id="${id}"]`).getByText('생성 근거 확인').click()
    await button('건너뛰기').waitFor()
  }
  await open(initial.job_id)
  await button('건너뛰기').click()
  await button('닫기').click()
  assert.deepEqual(await request('GET', path), before)
  assert.deepEqual(await request('GET', sourcePath), original)
  const clarification = answers => ({ scope: 'SELECTED', targets: [draft.target], regeneration_mode: 'BODY',
    clarification: { job_id: initial.job_id, sourceId, answers } })
  const answer = { field: 'outcome', value: '검색 지연 감소' }
  for (const answers of [[answer, answer], Array(6).fill(answer), [{ field: 'contribution', value: '변경' }],
    [{ field: 'startMonth', value: '2024-05' }, { field: 'endMonth', value: '2023-01' }]]) {
    assert.equal((await api.post(jobs, { data: clarification(answers) })).status(), 400)
  }
  const other = await browser.newPage()
  await loginFixture(other)
  const stranger = testApi(other)
  assert.equal((await stranger.post(jobs, { data: clarification([answer]) })).status(), 404)
  assert.equal((await stranger.fetch(sourcePath, {})).status(), 404)
  async function submit(name, status = 202) {
    const pending = page.waitForResponse(response => response.url().endsWith(jobs) && response.request().method() === 'POST')
    await button(name).click()
    const response = await pending
    assert.equal(response.status(), status, await response.text())
    if (status === 202) return result((await response.json()).response.job_id)
  }
  await open(initial.job_id)
  await page.getByRole('textbox', { name: /어떤 성과/ }).fill('한도초과')
  const failedRequest = page.waitForResponse(response => response.url().endsWith(jobs) && response.request().method() === 'POST')
  await button('이번에만 사용해 생성').click()
  assert.equal((await failedRequest).status(), 202)
  await page.getByRole('dialog').getByText(/ChatGPT 사용 한도/).waitFor()
  assert.equal(await page.getByRole('textbox', { name: /어떤 성과/ }).inputValue(), '한도초과')
  await page.getByRole('textbox', { name: /어떤 성과/ }).fill(answer.value)
  await submit('이번에만 사용해 생성', 403)
  assert.equal(await page.getByRole('textbox', { name: /어떤 성과/ }).inputValue(), answer.value)
  assert.deepEqual(await request('GET', sourcePath), original)
  const temporary = await submit('이번에만 사용해 생성')
  assert.equal(temporary.result.drafts[0].content, answer.value)
  assert.equal((await request('GET', path)).bodies[0].content, answer.value)
  assert.equal(temporary.result.drafts[0].source_facts[sourceId], answer.value)
  assert.deepEqual(await request('GET', sourcePath), original)
  assert.deepEqual(await lookup(initial.job_id), initial)
  const unrelated = await documentPath('다음 문서')
  const next = await result((await request('POST', unrelated + '/generation-jobs', { scope: 'ALL' })).job_id)
  assert.equal(next.result.drafts[0].content, '검색 구현')
  assert.equal((await api.post(unrelated + '/generation-jobs', { data: clarification([answer]) })).status(), 400)
  assert.equal((await api.post(jobs, { data: clarification([answer]) })).status(), 409)
  await open(temporary.job_id)
  await page.getByLabel('언제 시작했나요?').fill('2024-03')
  await page.getByLabel('언제 끝났나요?').fill('2024-08')
  const save = page.getByRole('checkbox', { name: /입력 없음 → 2024-03/ })
  assert.equal(await save.isChecked(), false)
  await save.check()
  if (process.env.CATCHUP_CLARIFICATION_SCREENSHOT) {
    await page.getByRole('dialog').screenshot({
      path: process.env.CATCHUP_CLARIFICATION_SCREENSHOT + (extracted ? '-extracted.png' : '-direct.png'),
    })
  }
  await submit('선택 항목 저장 후 생성')
  const stored = await request('GET', sourcePath)
  assert.equal(stored.startMonth, '2024-03')
  assert.ok(!stored.endMonth && !stored.outcome)
  assert.deepEqual(stored.attachments, original.attachments)
  if (!extracted) assert.equal(stored.attachments.length, 1)
  assert.equal(stored.organization, original.organization)
  const fresh = await result((await request('POST', jobs, { scope: 'ALL' })).job_id)
  await open(fresh.job_id)
  await page.getByRole('textbox', { name: /어떤 성과/ }).fill('새 결과')
  await page.getByRole('checkbox', { name: /새 결과/ }).check()
  await request('PUT', sourcePath, { ...source, name: '수정한 원본', start_month: '2024-03',
    attachment_ids: stored.attachments.map(item => item.attachmentId) })
  const changed = await request('GET', sourcePath)
  await submit('선택 항목 저장 후 생성', 409)
  assert.deepEqual(await request('GET', sourcePath), changed)
  assert.equal(changed.name, '수정한 원본')
  const latest = await result((await request('POST', jobs, { scope: 'ALL' })).job_id)
  await open(latest.job_id)
  await page.getByRole('textbox', { name: /어떤 성과/ }).fill('삭제 경합')
  await page.getByRole('checkbox', { name: /삭제 경합/ }).check()
  assert.ok((await api.delete(sourcePath, {})).ok())
  await submit('선택 항목 저장 후 생성', 404)
  assert.equal((await api.fetch(sourcePath, {})).status(), 404)
})

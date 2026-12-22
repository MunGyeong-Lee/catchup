const assert = require('node:assert/strict')
const { test } = require('node:test')
const { loginFixture, testApi } = require('./account.cjs')
const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM } = process.env

// 격리한 Spring 서버와 모의 AI 제공자를 사용한다.
test('개인 작성 설정을 네 유형에 적용하고 해제, 격리, 사본과 경합을 검증한다', {
  skip: process.env.CATCHUP_PREFERENCE_FIXTURE !== '1',
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  const page = await browser.newPage({ baseURL: CATCHUP_BROWSER_URL, viewport: { width: 390, height: 830 } })
  page.setDefaultTimeout(7000)
  t.after(async () => {
    if (!t.passed) console.log(await page.locator('body').innerText())
    await browser.close()
  })
  await loginFixture(page)
  const api = testApi(page)
  const path = '/api/writing-preferences'
  async function read(response, status = 200) {
    assert.equal(response.status(), status, await response.text())
    return (await response.json()).response
  }
  const get = async url => read(await api.fetch(url, {}))
  const post = async (url, data) => read(await api.post(url, { data }), 201)
  const button = name => page.getByRole('button', { name, exact: true })
  const reference = { source_type: 'REFERENCE', name: '개인 예시', content: '원문노출금지' }
  const id = (await post('/api/sources', reference)).sourceId
  const sourcePath = '/api/sources/' + id
  await read(await api.put(sourcePath + '/analysis', { data: {
    style: '단문', layout: '한 단', sequence: '시간순', size: '10pt', color: '검정',
  } }))
  const fact = (await post('/api/sources', { source_type: 'EXPERIENCE', name: '검색', title: '검색', contribution: '검색 구현' })).sourceId
  const types = { RESUME: '이력서', COVER_LETTER: '자기소개서', PORTFOLIO: '포트폴리오', CAREER_DESCRIPTION: '경력기술서' }
  const templates = {}
  for (const [type, name] of Object.entries(types)) {
    const layout = type === 'COVER_LETTER' ? { heading_id: 1, paragraph_ids: [1] } : {
      orientation: 'PORTRAIT', blocks: [{ id: 1, type: 'TEXT', title: '경험',
        placement: { row: 1, column: 1, row_span: 4, column_span: 12 } }],
    }
    templates[type] = (await post('/api/templates', { document_type: type, title: name + ' 예시',
      structure: { pages: [layout] } })).template_id
  }
  await page.goto('/')
  await button('내 문서').click()
  await button('문서 만들기').click()
  const panel = page.locator('.writing-preferences')
  await panel.locator('summary').click()
  for (const [label, value] of Object.entries({ 기본문체: '개인문체', 디자인방향: '남색계열', 작성방향: '기여먼저', 제외표현: '금지어231' })) {
    await panel.getByLabel(new RegExp(label.slice(0, -2) + ' *' + label.slice(-2))).fill(value)
  }
  for (const [type, name] of Object.entries(types)) await panel.getByLabel(name).selectOption(String(templates[type]))
  await panel.getByLabel('개인 예시').check()
  const save = async label => {
    const result = page.waitForResponse(r => r.url().endsWith(path) && r.request().method() === 'PUT')
    await button(label).click()
    return read(await result)
  }
  const saved = await save('개인 설정 저장')
  assert.deepEqual(saved.templates, templates)
  assert.deepEqual(await get(path), saved)
  assert.deepEqual(saved.personal.references, [id])
  await page.reload()
  const template = page.getByRole('combobox', { name: '템플릿', exact: true })
  for (const type of Object.keys(types)) {
    await page.getByLabel('문서 유형').selectOption(type)
    await page.getByText('제외 표현 · 개인 기본값 · 금지어231').waitFor()
    assert.equal(await template.inputValue(), String(templates[type]))
  }
  await page.getByLabel('문서 유형').selectOption('RESUME')
  await template.selectOption('')
  await page.locator('.writing-scopes summary').click()
  await button('모두 해제').click()
  await button('문체 해제').click()
  await page.locator('.writing-scopes').getByLabel('디자인', { exact: true }).fill('회색')
  assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth))
  if (process.env.CATCHUP_PREFERENCE_SCREENSHOT) await page.screenshot({ path: process.env.CATCHUP_PREFERENCE_SCREENSHOT, fullPage: true })
  const created = page.waitForResponse(r => r.url().endsWith('/documents/drafts'))
  await button('직접 작성').click()
  const documentPath = '/api/documents/' + (await read(await created, 201)).guid_id
  const original = await get(documentPath)
  assert.deepEqual(original.writing_settings.personal, saved.personal)
  assert.deepEqual(original.writing_settings.overrides.global, { references: [], tone: '', design: '회색' })
  assert.ok(!JSON.stringify(original).includes('원문노출금지'))
  assert.equal(original.writing_settings.copies[id].linkOnly, true)
  const other = await browser.newPage()
  await loginFixture(other)
  const otherApi = testApi(other)
  const blank = await read(await otherApi.fetch(path, {}))
  assert.deepEqual(blank.personal, {})
  for (const fields of [{ references: [id] }, { templates }]) {
    assert.equal((await otherApi.put(path, { data: { revision: blank.revision, ...fields } })).status(), 400)
  }
  for (const fields of [{ references: [fact] }, { references: [id, id] }, { templates: { RESUME: templates.COVER_LETTER } }]) {
    assert.equal((await api.put(path, { data: { revision: saved.revision, ...fields } })).status(), 400)
  }
  assert.deepEqual(await get(path), saved)
  const certificate = await post('/api/sources', {
    source_type: 'CERTIFICATION', name: 'AWS', certificate_name: 'AWS', issued_on: '2025-06-21',
  })
  const guided = await post('/api/documents', { guid_type: 'RESUME', template_id: templates.RESUME, title: '설정 전달',
    pages: [{ page_number: 1, blocks: [{ block_id: 1, materials: { source_ids: [certificate.sourceId] } }] }] })
  const guidedPath = '/api/documents/' + guided.guid_id
  const plan = await read(await api.post(guidedPath + '/writing-plan'))
  assert.equal(plan.sections['1:b1'].tone, '개인문체')
  const draft = await post('/api/documents/drafts', { guid_type: 'RESUME' })
  const automatic = await get('/api/documents/' + draft.guid_id)
  assert.equal(automatic.writing_settings.copies[id].linkOnly, true)
  await read(await api.put(sourcePath, { data: { source_type: 'OTHER_TEXT', name: '다른 자료', content: '메모', attachment_ids: [] } }))
  await read(await api.put(sourcePath, { data: { ...reference, attachment_ids: [] } }))
  assert.equal((await get(path)).personal.references, undefined)
  await read(await api.delete('/api/templates/' + templates.RESUME))
  const current = await get(path)
  assert.equal(current.templates.RESUME, undefined)
  const results = await Promise.all(['새문체', '다른문체'].map(tone =>
    api.put(path, { data: { revision: current.revision, tone, references: [id] } })))
  assert.deepEqual(results.map(r => r.status()).sort(), [200, 409])
  assert.equal((await api.post('/api/documents/drafts', { data: {
    guid_type: 'RESUME', manual: true, preference_revision: saved.revision,
  } })).status(), 409)
  const repeated = await read(await api.post(guidedPath + '/writing-plan'))
  assert.equal(repeated.sections['1:b1'].tone, '개인문체')
  const job = await read(await api.post(guidedPath + '/generation-jobs', { data: { scope: 'ALL' } }), 202)
  await page.waitForFunction(async jobId => {
    const response = await fetch('/api/generation-jobs/' + jobId)
    return (await response.json()).response.result?.application_status === 'APPLIED'
  }, job.job_id)
  await read(await api.delete(sourcePath))
  assert.equal((await get(path)).personal.references, undefined)
  assert.equal((await get(documentPath)).writing_settings.personal.exclusions, '금지어231')
  await button('← 가이드 상세 닫기').click()
  await button('문서 만들기').click()
  await panel.locator('summary').click()
  assert.deepEqual((await save('개인 설정 초기화')).personal, {})
  assert.deepEqual((await get(path)).templates, {})
})

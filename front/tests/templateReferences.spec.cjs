const { loginFixture, testApi } = require('./account.cjs')
const assert = require('node:assert/strict')
const { test } = require('node:test')
const { join } = require('node:path')
const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM, CATCHUP_EXPORT_ARTIFACTS } = process.env

test('template scopes and document copies survive reference updates and removal', {
  skip: !(CATCHUP_BROWSER_URL && CATCHUP_PLAYWRIGHT_MODULE && CATCHUP_CHROMIUM),
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  t.after(() => browser.close())
  const page = await browser.newPage({ baseURL: CATCHUP_BROWSER_URL })
  page.setDefaultTimeout(6000)
  await loginFixture(page)
  const api = testApi(page)
  const button = name => page.getByRole('button', { name, exact: true })
  const panel = page.locator('.writing-scopes')
  const result = async (response, status = 200) => {
    assert.equal(response.status(), status, await response.text())
    return (await response.json()).response
  }
  const get = async path => result(await page.request.get(path))
  const save = async (path, method, label) => {
    const request = page.waitForResponse(item => item.request().method() === method && item.url().endsWith(path))
    await button(label).click()
    return result(await request, method === 'POST' ? 201 : 200)
  }
  const capture = async name => {
    if (CATCHUP_EXPORT_ARTIFACTS) await panel.screenshot({ path: join(CATCHUP_EXPORT_ARTIFACTS, name + '.png') })
  }
  const source = name => ({ source_type: 'REFERENCE', name, content: name + ' 문체 예시' })
  const ids = []
  for (const name of ['자료 A', '자료 B', '자료 C', '자료 D']) {
    ids.push((await result(await api.post('/api/sources', { data: source(name) }), 201)).sourceId)
  }
  const analysisPath = '/api/sources/' + ids[2] + '/analysis'
  const analysis = { style: '짧은 문장', layout: '한 단', sequence: '시간순', size: '10pt', color: '검정' }
  await result(await api.put(analysisPath, { data: analysis }))
  const data = { title: '범위 검증', document_type: 'RESUME',
    structure: { pages: [{ orientation: 'PORTRAIT', blocks: [
      { id: 1, type: 'TEXT', placement: { row: 1, column: 1, row_span: 4, column_span: 4 } },
    ] }] } }
  const templateId = (await result(await api.post('/api/templates', { data }), 201)).template_id
  const templatePath = '/api/templates/' + templateId
  await page.goto('/')
  await button('템플릿').click()
  await button(data.title).click()
  await panel.locator('summary').click()
  await panel.getByLabel('문체', { exact: true }).fill('간결하게')
  for (const name of ['자료 A', '자료 B']) await panel.getByLabel(name).check()
  await panel.getByLabel('적용 범위').selectOption('b1')
  await button('모두 해제').click()
  for (const name of ['자료 C', '자료 D']) await panel.getByLabel(name).check()
  await panel.getByLabel('작성 규칙').fill('결과 먼저')
  await save(templatePath, 'PUT', '템플릿 저장')
  const defaults = (await get(templatePath)).writing_settings.defaults
  assert.deepEqual(defaults.global.references, ids.slice(0, 2))
  assert.deepEqual(defaults.b1.references, ids.slice(2))
  await page.reload()
  await panel.locator('summary').click()
  await panel.getByLabel('적용 범위').selectOption('b1')
  await panel.getByText('템플릿 전체 · 간결하게').waitFor()
  await capture('template')
  await button('← 템플릿').click()
  await button('가이드 목록').click()
  await button('가이드 생성').click()
  await page.getByRole('combobox', { name: '템플릿', exact: true }).selectOption(String(templateId))
  await page.getByLabel('가이드 제목').fill('사본 검증')
  await panel.locator('summary').click()
  await panel.getByLabel('분량').fill('200자')
  const saved = await save('/api/documents', 'POST', '가이드 저장')
  const path = '/api/documents/' + saved.guid_id
  await page.getByRole('heading', { name: '저장된 가이드' }).waitFor()
  const original = await get(path)
  const versions = async () => (await get(path + '/versions?page_number=1&page_size=10')).items
  const initial = (await versions())[0]
  await result(await api.fetch(path + '/bodies', { method: 'PATCH', data: {
    guid_type: 'RESUME', expected_updated_at: original.updated_at,
    bodies: [{ page_number: 1, block_id: 1, content: '직접 편집한 본문' }],
  } }))
  const before = await get(path)
  assert.deepEqual(before.writing_settings.defaults, defaults)
  assert.equal(before.writing_settings.overrides.global.length, '200자')
  const reopen = async () => {
    await page.reload()
    await panel.waitFor()
  }
  await result(await api.put('/api/sources/' + ids[2], { data: { ...source('변경한 C'), attachment_ids: [] } }))
  await result(await api.put(analysisPath, { data: { ...analysis, style: '능동형 문장' } }))
  await reopen()
  const unchanged = (await get(path)).writing_settings.copies[ids[2]]
  assert.equal(unchanged.name, '자료 C')
  assert.equal(unchanged.analysis.style, '짧은 문장')
  await panel.getByLabel(/자료 C 원본 변경 반영/).check()
  await capture('refresh')
  await save(path, 'PUT', '가이드 저장')
  const refreshed = (await get(path)).writing_settings.copies[ids[2]]
  assert.equal(refreshed.name, '변경한 C')
  assert.equal(refreshed.analysis.style, '능동형 문장')
  assert.deepEqual((await get(path)).bodies, before.bodies)
  assert.equal((await get(path + '/versions/' + initial.version_id)).writing_settings.copies[ids[2]].name, '자료 C')
  assert.ok((await versions()).length >= 3)
  await result(await api.delete('/api/sources/' + ids[3]))
  await page.route('**/api/ai/connection', route => route.fulfill({ json: { error: null, response: {
    connectionStatus: 'READY', operationStatus: 'IDLE', generationAvailable: true,
  } } }))
  await reopen()
  await panel.getByText(/자료 D.*재생성/).waitFor()
  await capture('detached')
  const warning = page.waitForEvent('dialog', { timeout: 6000 })
  const generate = button('전체 생성').click()
  const confirmation = await warning
  assert.match(confirmation.message(), /자료 D.*재생성/)
  await confirmation.dismiss()
  await generate
  assert.deepEqual((await get(path)).bodies, before.bodies)
  assert.deepEqual((await get(path)).writing_settings.defaults.b1.references, [ids[2]])
  assert.deepEqual((await get(templatePath)).writing_settings.defaults.b1.references, [ids[2]])
  const fresh = await result(await api.post('/api/documents', { data: {
    guid_type: 'RESUME', template_id: templateId, title: '새 문서',
    pages: [{ page_number: 1, blocks: [{ block_id: 1 }] }],
  } }), 201)
  const copy = await get('/api/documents/' + fresh.guid_id)
  assert.deepEqual(copy.writing_settings.detached, ['자료 D'])
  assert.equal(copy.writing_settings.copies[ids[2]].name, '변경한 C')
  for (const type of ['PORTFOLIO', 'CAREER_DESCRIPTION', 'COVER_LETTER']) {
    const paragraph = type === 'COVER_LETTER'
    const position = paragraph ? 'p7_1' : 'b1'
    const scopes = { global: { tone: '기본', references: ids.slice(0, 2) }, [position]: { ai: false, references: [] } }
    const template = await result(await api.post('/api/templates', { data: {
      ...data, document_type: type, writing_settings: scopes,
      structure: paragraph ? { pages: [{ heading_id: 7, paragraph_ids: [1] }] } : data.structure,
    } }), 201)
    const document = await result(await api.post('/api/documents', { data: {
      title: type, guid_type: type, template_id: template.template_id,
      pages: [paragraph ? { page_number: 1, paragraphs: [{ paragraph_id: 1, guidelines: '' }] }
        : { page_number: 1, blocks: [{ block_id: 1 }] }],
    } }), 201)
    assert.deepEqual((await get('/api/documents/' + document.guid_id)).writing_settings.defaults, scopes)
  }
  const fact = { source_type: 'CERTIFICATION', name: '본인 자격증', certificate_name: 'SQLD',
    issued_on: '2024-06-21', attachment_ids: [] }
  await result(await api.put('/api/sources/' + ids[0], { data: fact }))
  assert.deepEqual((await get(path)).writing_settings.defaults.global.references, [ids[1]])
  assert.equal((await api.post('/api/templates', { data: {
    ...data, writing_settings: { global: { references: [ids[0]] } },
  } })).status(), 400)
  await result(await api.put('/api/sources/' + ids[0], { data: { ...source('재등록'), attachment_ids: [] } }))
  assert.deepEqual((await get(path)).writing_settings.defaults.global.references, [ids[1]])
  if (process.env.CATCHUP_EVIDENCE_FIXTURE === '1') {
    const receipt = await result(await api.post('/api/documents/' + fresh.guid_id + '/generation-jobs',
      { data: { scope: 'ALL' } }), 202)
    assert.ok(receipt.job_id)
  }
  if (CATCHUP_EXPORT_ARTIFACTS) {
    const { writeFile } = require('node:fs/promises')
    await writeFile(join(CATCHUP_EXPORT_ARTIFACTS, 'responses.json'), JSON.stringify({
      before, after: await get(path), fresh: copy, versions: await versions(),
    }, null, 2))
  }
  const other = await browser.newPage({ baseURL: CATCHUP_BROWSER_URL })
  await loginFixture(other)
  assert.equal((await testApi(other).post('/api/templates', { data: {
    ...data, writing_settings: { global: { references: ids.slice(0, 2) } },
  } })).status(), 400)
})

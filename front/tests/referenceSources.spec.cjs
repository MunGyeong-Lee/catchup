const { browserUrl, requireDisposableApp } = require('./browserGuard.cjs')
const { applicationFor } = require('./browserProxy.cjs')
const { loginFixture, testApi } = require('./account.cjs')
const assert = require('node:assert/strict')
const { test } = require('node:test')
const { randomUUID } = require('node:crypto')

const { CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM } = process.env
const skip = !(browserUrl && CATCHUP_PLAYWRIGHT_MODULE && CATCHUP_CHROMIUM)

// Use a disposable database and object store. Each scenario creates its own test account.
async function openWorkspace(t) {
  const browser = await requireDisposableApp()
  t.after(() => browser.close())
  const page = await browser.newPage({ baseURL: browserUrl })
  page.setDefaultTimeout(10000)
  await loginFixture(page)
  return page
}

test('reference scopes survive registration, filtering, editing and document selection', { skip }, async t => {
  const page = await openWorkspace(t)
  const api = testApi(page)
  const button = name => page.getByRole('button', { name, exact: true })
  const scope = name => page.getByRole('checkbox', { name, exact: true })
  const detail = () => page.waitForResponse(response => response.request().method() === 'GET'
    && /\/api\/sources\/\d+$/.test(response.url()))
  await page.goto('/')
  await button('소스 등록').click()
  await page.locator('#source-type').click()
  await page.getByRole('option', { name: '레퍼런스' }).click()
  await page.locator('#name').fill('작성 샘플')
  await page.locator('#content').fill('짧은 문장을 사용합니다.')
  assert.ok(await scope('자동').isChecked())
  await scope('레이아웃').check()
  await scope('문체 및 어투').check()
  assert.ok(!(await scope('자동').isChecked()))
  const saved = detail()
  await button('소스 등록').click()
  const source = (await (await saved).json()).response
  assert.equal(source.sourceType, 'REFERENCE')
  assert.deepEqual(source.referenceScopes, ['LAYOUT', 'WRITING_STYLE'])
  await page.getByText('레이아웃, 문체 및 어투', { exact: true }).waitFor()
  await button('← 소스 목록').click()
  await button('레퍼런스').click()
  await button('작성 샘플 수정').click()
  assert.ok(await scope('레이아웃').isChecked())
  await scope('자동').check()
  const edited = detail()
  await button('수정 저장').click()
  assert.deepEqual((await (await edited).json()).response.referenceScopes, ['AUTO'])
  const legacy = await api.post('/api/sources', { data: {
    source_type: 'WRITING_STYLE', name: '이전 문체', content: '결론부터 씁니다.',
  } })
  assert.equal(legacy.status(), 201)
  const legacyId = (await legacy.json()).response.sourceId
  await button('← 소스 목록').click()
  await button('내 문서').click()
  await button('새 문서 만들기').click()
  const settings = page.locator('.document-settings')
  await settings.getByRole('button', { name: /^레퍼런스/ }).click()
  await scope('작성 샘플').check()
  await button('완료').click()
  await settings.getByRole('button', { name: /^소스/ }).click()
  await scope('이전 문체').check()
  await button('완료').click()
  const created = page.waitForResponse(item => item.request().method() === 'POST' && item.url().endsWith('/api/documents'))
  await button('저장').click()
  const response = await created
  assert.equal(response.status(), 201)
  assert.deepEqual(response.request().postDataJSON().sourceIds, [source.sourceId, legacyId])
})

test('attachment-only references accept PNG, JPEG and PDF and reject WebP and mixed scopes', { skip }, async t => {
  const page = await openWorkspace(t)
  const api = testApi(page)
  for (const [name, bytes, status] of [
    ['sample.png', [137, 80, 78, 71, 13, 10, 26, 10], 201],
    ['sample.jpg', [255, 216, 255], 201],
    ['sample.pdf', Buffer.from('%PDF-1.7'), 201],
    ['sample.webp', Buffer.from('RIFF1234WEBP'), 400],
  ]) {
    const multipart = new FormData()
    multipart.append('source', new Blob([JSON.stringify({ source_type: 'REFERENCE', name })],
      { type: 'application/json' }), 'source.json')
    multipart.append('requestId', randomUUID())
    multipart.append('files', new Blob([Buffer.from(bytes)]), name)
    const result = await api.post('/api/sources', { multipart })
    assert.equal(result.status(), status, await result.text())
    if (status === 400) continue
    const path = '/api/sources/' + (await result.json()).response.sourceId
    const stored = (await (await testApi(page).get(path)).json()).response
    assert.equal(stored.attachments[0].name, name)
    assert.deepEqual(stored.referenceScopes, ['AUTO'])
    assert.equal((await api.put(path, { data: { name, source_type: 'REFERENCE', attachment_ids: [] } })).status(), 400)
  }
  const mixed = await api.post('/api/sources', { data: {
    source_type: 'REFERENCE', name: '혼합', content: '예시', reference_scopes: ['AUTO', 'STRUCTURE'],
  } })
  assert.equal(mixed.status(), 400)
  assert.ok((await mixed.json()).field_errors.referenceScopes)
})

test('edits an attachment-only reference and replaces its last file after validation', { skip }, async t => {
  const page = await openWorkspace(t)
  const button = name => page.getByRole('button', { name, exact: true })
  const detail = () => page.waitForResponse(response => response.request().method() === 'GET'
    && /\/api\/sources\/\d+$/.test(response.url()))
  const pdf = name => ({ name, mimeType: 'application/pdf', buffer: Buffer.from('%PDF-1.7\nSample') })
  await page.goto('/')
  await button('소스 등록').click()
  await page.locator('#source-type').click()
  await page.getByRole('option', { name: '레퍼런스' }).click()
  await page.locator('#name').fill('첨부 전용')
  await page.locator('#attachments').setInputFiles(pdf('original.pdf'))
  const created = detail()
  await button('소스 등록').click()
  const original = (await (await created).json()).response
  assert.deepEqual(original.referenceScopes, ['AUTO'])
  assert.equal(original.attachments[0].name, 'original.pdf')
  await button('← 소스 목록').click()
  await button('첨부 전용 수정').click()
  await page.getByRole('checkbox', { name: '구성', exact: true }).check()
  await page.getByRole('checkbox', { name: '시각 스타일', exact: true }).check()
  await button('첨부 삭제').click()
  const rejected = page.waitForResponse(response => response.request().method() === 'PUT' && response.status() === 400)
  await button('수정 저장').click()
  assert.ok((await (await rejected).json()).field_errors.content)
  await page.getByText('본문 또는 첨부 파일을 입력해 주세요.', { exact: true }).waitFor()
  await page.locator('#edit-attachments').setInputFiles(pdf('replacement.pdf'))
  const updated = detail()
  await button('수정 저장').click()
  const replacement = (await (await updated).json()).response
  assert.equal(replacement.sourceId, original.sourceId)
  assert.deepEqual(replacement.referenceScopes, ['STRUCTURE', 'VISUAL_STYLE'])
  assert.deepEqual(replacement.attachments.map(file => file.name), ['replacement.pdf'])
  await page.getByText('구성, 시각 스타일', { exact: true }).waitFor()
})

// The isolated provider rejects the first 한도테스트 request and succeeds on explicit retry.
test('manual edits survive quota errors and retry until the selected result is applied',
  { skip: skip || !process.env.CATCHUP_REFERENCE_FIXTURE }, async t => {
    const page = await openWorkspace(t)
    const api = testApi(page)
    const button = name => page.getByRole('button', { name, exact: true })
    await page.goto('/')
    await button('소스 등록').click()
    await page.locator('#source-type').click()
    await page.getByRole('option', { name: '레퍼런스' }).click()
    await page.locator('#name').fill('분석 예시')
    await page.locator('#content').fill('한도테스트 ' + randomUUID())
    const created = page.waitForResponse(response => response.status() === 201 && response.url().endsWith('/api/sources'))
    await button('소스 등록').click()
    const path = '/api/sources/' + (await (await created).json()).response.sourceId + '/analysis'
    const read = async () => (await (await api.fetch(path, {})).json()).response
    await page.getByText(/사용 한도에 도달/).waitFor()
    assert.equal((await read()).status, 'LIMIT')
    assert.equal((await api.put(path, { data: {} })).status(), 400)
    await button('직접 편집').click()
    await page.getByLabel('문체 및 어투', { exact: true }).fill('직접 작성한 문체')
    await button('편집본 저장').click()
    await page.getByText('내 편집본 사용 중').waitFor()
    assert.equal((await read()).current.style, '직접 작성한 문체')
    await button('분석 다시 시도').click()
    await page.getByText('AI 분석 결과', { exact: true }).waitFor()
    if (process.env.CATCHUP_REFERENCE_SCREENSHOT) {
      await page.setViewportSize({ width: 1280, height: 1600 })
      await page.getByText('저장했어요.', { exact: true }).waitFor({ state: 'hidden' })
      await page.getByRole('region', { name: '레퍼런스 분석' }).screenshot({ path: process.env.CATCHUP_REFERENCE_SCREENSHOT })
    }
    const result = await read()
    assert.equal(result.current.style, '직접 작성한 문체')
    assert.equal(result.candidate.style, '간결한 문장')
    assert.equal((await api.post(path + '/apply?job=' + randomUUID())).status(), 400)
    await button('편집본 대신 AI 결과 적용').click()
    await page.getByText('내 편집본 사용 중').waitFor({ state: 'detached' })
    assert.equal((await read()).current.style, '간결한 문장')
    await button('재분석').click()
    await button('재분석').waitFor()
    assert.notEqual((await read()).job, result.job)
  })

test('only the owner can read or change reference analysis in the same application', { skip }, async t => {
  const browser = await requireDisposableApp()
  t.after(() => browser.close())
  const ownerPage = await browser.newPage()
  const otherPage = await browser.newPage()
  assert.notEqual(ownerPage.context(), otherPage.context())
  assert.equal(applicationFor(ownerPage), applicationFor(otherPage))
  await loginFixture(ownerPage)
  await loginFixture(otherPage)
  const owner = testApi(ownerPage)
  const other = testApi(otherPage)
  const created = await owner.post('/api/sources', { data: {
    source_type: 'REFERENCE', name: '소유자 검증', content: '편집 전 내용',
  } })
  assert.equal(created.status(), 201)
  const path = '/api/sources/' + (await created.json()).response.sourceId + '/analysis'
  const edit = { layout: '', style: '소유자 편집본', sequence: '', size: '', color: '' }
  assert.equal((await owner.put(path, { data: edit })).status(), 200)
  const [allowed, denied] = await Promise.all([owner.get(path), other.get(path)])
  assert.equal(allowed.status(), 200)
  assert.equal(denied.status(), 404)
  const analysis = (await allowed.json()).response
  assert.deepEqual(analysis.current, edit)
  assert.equal((await other.put(path, { data: { ...edit, style: '타인 수정' } })).status(), 404)
  assert.equal((await other.post(path + '/retry')).status(), 404)
  assert.equal((await other.post(path + '/apply?job=' + (analysis.job ?? randomUUID()))).status(), 404)
  assert.deepEqual((await (await owner.get(path)).json()).response.current, edit)
})

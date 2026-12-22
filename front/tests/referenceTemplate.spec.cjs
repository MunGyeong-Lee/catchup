const assert = require('node:assert/strict')
const { test } = require('node:test')
const { writeFile } = require('node:fs/promises')
const { join } = require('node:path')
const { loginFixture, testApi } = require('./account.cjs')
const { CATCHUP_BROWSER_URL, CATCHUP_CHROMIUM, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_EXPORT_ARTIFACTS } = process.env

// The isolated Spring provider echoes a forbidden rule on 반사, delays 지연 and simulates 한도 and 미연결.
test('designs from scoped references, rejects echoes and reuses edited templates and drafts', {
  skip: process.env.CATCHUP_REFERENCE_TEMPLATE_FIXTURE !== '1',
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  const page = await browser.newPage({ baseURL: CATCHUP_BROWSER_URL, viewport: { width: 1440, height: 1440 } })
  page.setDefaultTimeout(7000)
  t.after(async () => {
    if (!t.passed) console.log((await page.locator('body').innerText()).slice(0, 1200))
    await browser.close()
  })
  page.on('pageerror', error => console.log(error.message))
  await loginFixture(page)
  const api = testApi(page)
  const button = name => page.getByRole('button', { name, exact: true })
  const result = async (response, status = 200) => {
    assert.equal(response.status(), status, await response.text())
    return (await response.json()).response
  }
  const save = async (path, label) => {
    const response = page.waitForResponse(r => r.url().endsWith(path) && r.request().method() === 'POST')
    await button(label).click()
    return result(await response, 201)
  }
  const secret = '가상문 771122 외계회사 12년 경력'
  const safe = async (name, data) => {
    const text = JSON.stringify(data)
    assert.doesNotMatch(text, /가상문|771122|외계회사|12년 경력|data:image/)
    if (CATCHUP_EXPORT_ARTIFACTS) await writeFile(join(CATCHUP_EXPORT_ARTIFACTS, name + '.json'), text)
  }
  const register = async (name, scopes) => (await result(await api.post('/api/sources', { data: {
    source_type: 'REFERENCE', name, content: secret, reference_scopes: scopes,
  } }), 201)).sourceId
  const layout = await register('배치 ' + secret, ['LAYOUT', 'STRUCTURE'])
  const tone = await register('문체 자료', ['WRITING_STYLE', 'VISUAL_STYLE'])
  const update = async (id, layout, style) => result(await api.put('/api/sources/' + id + '/analysis', {
    data: { style, layout, sequence: '기술 다음 경험', size: '12pt', color: '남색' },
  }))
  await update(layout, '가로형', '반사')
  await update(tone, '반사', '개조식 ' + secret)
  const path = '/api/templates/suggestions'
  const other = await browser.newPage()
  await loginFixture(other)
  assert.equal((await testApi(other).post(path, { data: { references: [layout] } })).status(), 400)
  const single = await result(await api.post(path, { data: { references: [tone] } }))
  assert.equal(single.structure.pages[0].orientation, 'PORTRAIT')
  await safe('single', single)
  await page.goto('/')
  await button('템플릿').click()
  await button('템플릿 생성').click()
  const panel = page.locator('.writing-scopes').first()
  await panel.locator('summary').click()
  const selectReferences = async () => {
    await panel.getByLabel(/배치 가상문/).check()
    await panel.getByLabel('문체 자료').check()
  }
  await selectReferences()
  const design = page.getByRole('region', { name: '레퍼런스 자동 설계' })
  const title = page.getByLabel('템플릿 제목')
  let calls = 0
  page.on('request', request => { if (request.url().endsWith(path)) calls++ })
  for (const [marker, status] of [['반사', 502], ['미연결', 404], ['한도', 429], ['지연', 200], ['가로형', 200]]) {
    await update(layout, marker + ' ' + secret, '반사')
    const response = page.waitForResponse(r => r.url().endsWith(path))
    await design.getByRole('button').first().click()
    if (marker === '지연') await title.fill('직접 입력')
    const reply = await response
    assert.equal(reply.status(), status, await reply.text())
    assert.doesNotMatch(await reply.text(), /가상문|771122|외계회사/)
    if (status !== 200) await design.getByRole('alert').waitFor()
    if (marker === '지연') await design.getByText(/편집 내용이 바뀌어/).waitFor()
    if (marker === '가로형') await safe('proposal', await reply.json())
  }
  assert.equal(calls, 5)
  assert.equal(await title.inputValue(), '직접 입력')
  await button('현재 배치를 제안으로 교체').click()
  await page.getByLabel('문서 유형').selectOption('CAREER_DESCRIPTION')
  const orientation = page.getByLabel('용지 방향').first()
  assert.equal(await orientation.inputValue(), 'LANDSCAPE')
  await orientation.selectOption('PORTRAIT')
  await button('1. 기술').click()
  await page.getByLabel('블록 제목').fill('선택 기술')
  await page.getByLabel('너비 (mm)', { exact: true }).fill('63')
  await title.click()
  await safe('preview', await page.locator('.template-pages').innerText())
  if (CATCHUP_EXPORT_ARTIFACTS) await page.locator('.freeform-board').first().screenshot({
    path: join(CATCHUP_EXPORT_ARTIFACTS, 'preview.png'),
  })
  const id = (await save('/api/templates', '템플릿 저장')).template_id
  const stored = await result(await api.fetch('/api/templates/' + id, {}))
  await safe('stored', stored)
  assert.equal(stored.document_type, 'CAREER_DESCRIPTION')
  assert.equal(stored.structure.pages.length, 2)
  const first = stored.structure.pages[0]
  assert.equal(first.orientation, 'PORTRAIT')
  assert.equal(first.blocks[0].title, '선택 기술')
  assert.equal(first.design.blocks[first.blocks[0].id].width, 63)
  assert.deepEqual(stored.writing_settings.defaults.global.references, [layout, tone])
  assert.equal(stored.writing_settings.copies[tone].analysis, undefined)
  await button('← 템플릿').click()
  await button('내 문서').click()
  await button('문서 만들기').click()
  await page.getByLabel('문서 유형').selectOption('CAREER_DESCRIPTION')
  await page.getByRole('combobox', { name: '템플릿', exact: true }).selectOption(String(id))
  const copy = await save('/api/documents', '직접 작성')
  const reused = await result(await api.fetch('/api/documents/' + copy.guid_id, {}))
  await safe('reused', reused)
  assert.deepEqual(reused.writing_settings.defaults.global.references, [layout, tone])
  assert.equal(reused.template_structure.pages[0].blocks[0].title, '선택 기술')
  await page.getByRole('heading', { name: '저장된 가이드' }).waitFor()
  await page.goBack()
  await button('문서 만들기').click()
  await panel.locator('summary').click()
  await selectReferences()
  await page.getByLabel('작성 요청 (선택)').fill('직접 정한 규칙')
  const draft = await save('/api/documents/drafts', '계획 먼저 검토')
  await page.getByLabel('전체 흐름').waitFor()
  const detail = await result(await api.fetch('/api/documents/' + draft.guid_id, {}))
  await safe('draft', detail)
  assert.deepEqual(detail.writing_settings.overrides.global.references, [layout, tone])
  const createDraft = async (type, settings, options = {}) => api.post('/api/documents/drafts', {
    data: { guid_type: type, writing_settings: settings, ...options },
  })
  const settings = { global: { references: [layout, tone] } }
  await update(layout, '한도', '반사')
  assert.equal((await createDraft('RESUME', settings)).status(), 429)
  const manual = await result(await createDraft('RESUME', settings, { manual: true }), 201)
  const manualDetail = await result(await api.fetch('/api/documents/' + manual.guid_id, {}))
  assert.equal(manualDetail.pages.length, 1)
  await safe('manual', manualDetail)
  await update(layout, '가로형', '반사')
  const letter = await result(await createDraft('COVER_LETTER', settings, { question: '직접 정한 문항' }), 201)
  const answer = await result(await api.fetch('/api/documents/' + letter.guid_id, {}))
  assert.equal(answer.pages[0].question, '직접 정한 문항')
  assert.equal(answer.pages.length, 2)
  await safe('letter', answer)
  const local = await result(await createDraft('PORTFOLIO', { b1: { references: [layout] } },
    { design_brief: '직접 정한 서식' }), 201)
  const portfolio = await result(await api.fetch('/api/documents/' + local.guid_id, {}))
  assert.equal(portfolio.template_structure.pages[0].design.designBrief, '직접 정한 서식')
  assert.equal(portfolio.writing_settings.defaults.global.references, undefined)
  assert.deepEqual(portfolio.writing_settings.overrides.b1.references, [layout])
  await safe('portfolio', portfolio)
  assert.equal(detail.template_structure.pages[0].orientation, 'LANDSCAPE')
  assert.equal(detail.template_structure.pages.length, 2)
  assert.equal(detail.writing_settings.overrides.global.rules, '직접 정한 규칙')
  await result(await api.post('/api/sources', { data: {
    source_type: 'EXPERIENCE', name: '정산', title: '정산 프로젝트', organization: '정산팀',
    contribution: '정산 배치 재처리 구현', outcome: '실패 건수 30% 감소',
  } }), 201)
  await button('계획 저장').click()
  await page.getByLabel('전체 흐름').waitFor({ state: 'hidden' })
  await button('← 가이드 상세 닫기').click()
  await button('문서 만들기').click()
  await panel.locator('summary').click()
  await selectReferences()
  const accepted = page.waitForResponse(r => r.url().endsWith('/generation-jobs'))
  const generated = await save('/api/documents/drafts', '바로 생성')
  const receipt = await result(await accepted, 202)
  for (let attempt = 0; attempt < 100; attempt++) {
    const job = await result(await api.fetch('/api/generation-jobs/' + receipt.job_id, {}))
    if (job.result || job.status === 'FAILED') {
      assert.equal(job.result?.application_status, 'APPLIED', JSON.stringify(job))
      const document = await result(await api.fetch('/api/documents/' + generated.guid_id, {}))
      assert.equal(document.template_structure.pages[0].orientation, 'LANDSCAPE')
      assert.equal(document.template_structure.pages[0].design.blocks[1].width, 75)
      assert.match(JSON.stringify(document), /정산/)
      await safe('generated', document)
      return
    }
    await new Promise(resolve => setTimeout(resolve, 100))
  }
  assert.fail('Generation timed out')
})

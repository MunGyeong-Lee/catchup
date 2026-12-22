const { loginFixture, testApi } = require('./account.cjs')
const assert = require('node:assert/strict')
const { randomUUID } = require('node:crypto')
const { join } = require('node:path')
const { test } = require('node:test')
const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM, CATCHUP_EXPORT_ARTIFACTS } = process.env

// Persist test documents on the isolated server. Intercept every AI request before opening the guide.
test('controls regeneration scope, locks, failure and retry without calling an AI provider', {
  skip: !(CATCHUP_BROWSER_URL && CATCHUP_PLAYWRIGHT_MODULE && CATCHUP_CHROMIUM && process.env.CATCHUP_LAYOUT_E2E === '1'),
  timeout: 90000,
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  const page = await browser.newPage({ baseURL: CATCHUP_BROWSER_URL, viewport: { width: 1350, height: 1000 } })
  await loginFixture(page)
  page.setDefaultTimeout(10000)
  const title = '재생성 검증 ' + randomUUID().slice(0, 8)
  const button = (name, scope = page) => scope.getByRole('button', { name, exact: true })
  const requests = []
  const errors = []
  page.on('pageerror', error => errors.push(error.message))
  let limited = false
  let templatePath
  let guidePath
  t.after(async () => {
    try {
      if (guidePath) await testApi(page).delete(guidePath)
      if (templatePath) await testApi(page).delete(templatePath)
    } finally {
      await browser.close()
    }
  })
  async function request(method, path, data) {
    const response = await testApi(page).fetch(path, { method, data })
    assert.ok(response.ok(), await response.text())
    return (await response.json()).response
  }
  const blocks = ['개발 배경', '도입 결과', '수동 기록'].map((title, index) => ({
    id: index + 1, type: 'TEXT', title, placement: { row: 1 + index * 4, column: 1, column_span: 12, row_span: 4 },
  }))
  const design = { commonStyle: { body: { fontSize: 11 } }, designBrief: '정돈된 구성', designAnalysis: '남색 제목', blocks: {} }
  for (const { id } of blocks) {
    const areas = (id === 1 ? ['배경', '목표'] : ['요약']).map((name, index) => ({ id: 'a' + index, name, ratio: 1 }))
    design.blocks[id] = { x: 5, y: (id - 1) * 80, width: 165, height: 70, zIndex: id, mode: id === 3 ? 'MANUAL' : 'AI',
      areas, content: areas.map(area => ({ id: 'text' + area.id, areaId: area.id, type: 'TEXT', role: 'body', text: area.name })) }
  }
  const template = await request('POST', '/api/templates', {
    title, document_type: 'PORTFOLIO', structure: { pages: [{ orientation: 'PORTRAIT', blocks, design }] },
  })
  templatePath = '/api/templates/' + template.template_id
  const guide = await request('POST', '/api/documents', { title, template_id: template.template_id,
    guid_type: 'PORTFOLIO', pages: [{ page_number: 1, blocks: blocks.map(block => ({ block_id: block.id })) }] })
  guidePath = '/api/documents/' + guide.guid_id
  const jobId = randomUUID()
  await page.route('**/api/**', route => {
    const req = route.request()
    const path = new URL(req.url()).pathname
    if (path === '/api/ai/connection') return route.fulfill({ json: { error: null, response: {
      connectionStatus: 'READY', generationAvailable: !limited, usageLimitReached: limited, operationStatus: 'IDLE',
    } } })
    if (!path.includes('generation-jobs')) return route.continue()
    if (req.method() === 'POST') {
      requests.push(req.postDataJSON())
      if (requests.length !== 5) return route.fulfill({ status: 409, json: { error: 'GENERATION_JOB_DUPLICATE' } })
      return route.fulfill({ status: 202, json: { error: null, response: { job_id: jobId } } })
    }
    if (path.endsWith('/events')) return route.fulfill({ status: 204 })
    errors.push('Unexpected generation status request')
    return route.abort()
  })
  await page.goto('/')
  await button('내 문서').click()
  await button(title).click()
  const dialog = page.getByRole('dialog', { name: 'AI 재생성' })
  const mode = name => dialog.getByRole('radio', { name, exact: true })
  const locks = dialog.getByRole('checkbox')
  const submit = button('재생성 시작', dialog)
  const instructions = dialog.getByRole('textbox', { name: '추가 요청사항' })
  const open = button('AI 재생성')
  const allWarning = dialog.getByText(/직접 수정한 본문과 디자인이 모두 초기화/)
  await open.click()
  assert.equal(await button('전체 생성').count(), 0)
  assert.ok(await mode('본문만').isChecked())
  assert.ok(await submit.isDisabled())
  assert.equal(await locks.count(), 3)
  assert.ok(!(await dialog.innerText()).includes('수동 기록'))
  await button('모두 잠금 해제', dialog).click()
  assert.equal(await dialog.locator('input[type=checkbox]:checked').count(), 3)
  await button('모두 잠금', dialog).click()
  assert.ok(await submit.isDisabled())
  await locks.first().check()
  await instructions.fill('이전 요청')
  await mode('전체').check()
  await allWarning.waitFor()
  assert.equal(await dialog.locator('input[type=checkbox]:checked').count(), 0)
  await locks.first().check()
  assert.ok(await submit.isDisabled())
  await button('모두 잠금 해제', dialog).click()
  assert.ok(await submit.isEnabled())
  if (CATCHUP_EXPORT_ARTIFACTS) await page.screenshot({ path: join(CATCHUP_EXPORT_ARTIFACTS, 'regenerate-all.png') })
  await mode('디자인만').check()
  assert.ok(!(await allWarning.isVisible()))
  assert.ok(await submit.isDisabled())
  await button('취소', dialog).click()
  await open.click()
  assert.ok(await mode('본문만').isChecked())
  assert.equal(await instructions.inputValue(), '')
  assert.ok(await submit.isDisabled())
  await instructions.fill('  수치 유지  ')
  for (const name of ['본문만', '디자인만', '블록만', '전체', '본문만']) {
    await mode(name).check()
    if (name === '전체') await button('모두 잠금 해제', dialog).click()
    else {
      assert.ok(await submit.isDisabled())
      await locks.first().check()
      if (name === '본문만') await locks.nth(1).check()
    }
    const [response] = await Promise.all([
      page.waitForResponse(item => item.url().endsWith(guidePath + '/generation-jobs')), submit.click(),
    ])
    if (response.status() === 409) {
      await dialog.getByText(/같은 대상의 생성 요청/).waitFor()
      assert.equal(await instructions.inputValue(), '  수치 유지  ')
    }
  }
  await dialog.waitFor({ state: 'hidden' })
  await page.getByText('AI가 작업물을 생성하고 있어요.').waitFor()
  await button(title).click()
  assert.deepEqual(requests.map(item => item.regeneration_mode), ['BODY', 'DESIGN', 'BLOCKS', 'ALL', 'BODY'])
  assert.deepEqual(requests[0].targets, [{ page_number: 1, block_id: 1, area_ids: ['a0', 'a1'] }])
  assert.deepEqual(requests[1].targets, [{ page_number: 1, block_id: 1 }])
  assert.deepEqual(requests[2].targets, requests[1].targets)
  assert.deepEqual(requests[3], { scope: 'ALL', regeneration_mode: 'ALL', instructions: '수치 유지' })
  await open.click()
  assert.ok(await submit.isDisabled())
  assert.equal(await instructions.inputValue(), '')
  await page.keyboard.press('Escape')
  await dialog.waitFor({ state: 'hidden' })
  await page.getByRole('textbox', { name: '디자인 요청사항', exact: true }).fill('')
  await open.click()
  await mode('전체').check()
  assert.ok(await submit.isDisabled())
  await dialog.getByText(/전체 재생성에는 문서 디자인/).waitFor()
  await mode('본문만').check()
  await locks.first().check()
  assert.ok(await submit.isEnabled())
  await button('취소', dialog).click()
  assert.deepEqual((await request('GET', guidePath)).template_structure.pages[0].design.blocks, design.blocks)
  // Cover letters use the same dialog but have only a body scope and paragraph coordinates.
  limited = true
  const letterTitle = title + ' 자소서'
  const letterTemplate = await request('POST', '/api/templates', {
    title: letterTitle, document_type: 'COVER_LETTER', structure: { pages: [{ heading_id: 1, paragraph_ids: [1, 2] }] },
  })
  let letterPath
  try {
    const letter = await request('POST', '/api/documents', { title: letterTitle, template_id: letterTemplate.template_id,
      guid_type: 'COVER_LETTER', pages: [{ page_number: 1, question: '지원 동기',
        paragraphs: [{ paragraph_id: 1, guidelines: '직무' }, { paragraph_id: 2, guidelines: '성과' }] }] })
    letterPath = '/api/documents/' + letter.guid_id
    const snapshot = await request('GET', letterPath)
    await request('PATCH', letterPath + '/bodies', { guid_type: 'COVER_LETTER', expected_updated_at: snapshot.updated_at,
      bodies: [{ page_number: 1, paragraph_id: 2, content: '두 번째 문단' }] })
    await button('← 가이드 상세 닫기').click()
    await button('나가기').click()
    await button(letterTitle).click()
    await button('문단 2').click()
    await page.getByRole('textbox', { name: '본문', exact: true }).fill('저장 전 편집한 문장')
    await button('AI 재생성 재시도').click()
    assert.equal(await dialog.getByRole('radio').count(), 1)
    assert.equal(await locks.count(), 1)
    await locks.first().check()
    await submit.click()
    await dialog.getByText(/같은 대상의 생성 요청/).waitFor()
    assert.deepEqual(requests.at(-1).targets, [{ page_number: 1, paragraph_id: 2 }])
    assert.equal((await request('GET', letterPath)).bodies[0].content, '저장 전 편집한 문장')
  } finally {
    if (letterPath) await testApi(page).delete(letterPath)
    await testApi(page).delete('/api/templates/' + letterTemplate.template_id)
  }
  assert.deepEqual(errors, [])
})

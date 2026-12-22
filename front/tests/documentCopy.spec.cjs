const assert = require('node:assert/strict')
const { test } = require('node:test')
const { loginFixture, testApi } = require('./account.cjs')
const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM } = process.env

// Run against isolated Spring and a posting provider matching 정산/검색 and citing 검색 구현.
test('독립 사본에서 회사와 추천을 바꾸고 잠금 해제한 위치만 다시 쓴다', {
  skip: process.env.CATCHUP_COPY_FIXTURE !== '1',
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  t.after(() => browser.close())
  const page = await browser.newPage({ baseURL: CATCHUP_BROWSER_URL })
  page.setDefaultTimeout(7000)
  await loginFixture(page)
  const api = testApi(page)
  async function request(method, path, data) {
    const response = await api.fetch(path, { method, data })
    const payload = await response.json()
    assert.ok(response.ok(), path + JSON.stringify(payload))
    return payload.response
  }
  const source = async data => (await request('POST', '/api/sources', data)).sourceId
  const company = name => source({ source_type: 'TARGET_COMPANY', name, company_name: name, content: name })
  const experience = title => source({ source_type: 'EXPERIENCE', name: title, title, contribution: title + ' 구현' })
  await company('미연결')
  await company('사용한도')
  const first = await company('정산 회사')
  const second = await company('검색 회사')
  const oldFact = await experience('정산')
  const newFact = await experience('검색')
  const matches = await request('POST', '/api/documents/job-matches/' + first + '?blockTitle=경험')
  assert.deepEqual(matches.matchList.map(item => item.sourceId), [oldFact])
  const title = '회사별 지원서'
  const template = await request('POST', '/api/templates', { title, document_type: 'RESUME',
    structure: { pages: [{ orientation: 'PORTRAIT', blocks: [1, 2, 3].map(id => ({ id, type: 'TEXT',
      title: '경험 ' + id, placement: { row: id * 4 - 3, column: 1, column_span: 12, row_span: 4 } })) }] } })
  const guide = await request('POST', '/api/documents', { title, guid_type: 'RESUME', template_id: template.template_id,
    pages: [{ page_number: 1, blocks: [1, 2, 3].map(block_id => ({ block_id, ...(block_id !== 3 && {
      materials: { company_id: first, source_ids: [oldFact], recommended_ids: [oldFact] },
    }) })) }] })
  const path = '/api/documents/' + guide.guid_id
  const get = path => request('GET', path)
  const stale = (await get(path)).updated_at
  await request('PATCH', path + '/bodies', { guid_type: 'RESUME', expected_updated_at: stale,
    bodies: [1, 2, 3].map(block_id => ({ page_number: 1, block_id, content: '이전 본문 ' + block_id })) })
  const original = await get(path)
  const versions = await get(path + '/versions')
  assert.equal((await api.post(path + '/copies?updated_at=' + stale)).status(), 409)
  const other = await browser.newPage()
  await loginFixture(other)
  assert.equal((await testApi(other).post(path + '/copies?updated_at=' + original.updated_at)).status(), 404)
  const button = name => page.getByRole('button', { name, exact: true })
  await page.goto('/')
  await button('내 문서').click()
  const copied = page.waitForResponse(res => res.url().includes('/copies?'))
  await button(title + ' 복제').click()
  const copy = '/api/documents/' + (await (await copied).json()).response.guid_id
  assert.notEqual(copy, path)
  assert.deepEqual((await get(copy)).bodies, original.bodies)
  const initialCopy = await get(copy)
  const change = { updatedAt: initialCopy.updated_at, previousCompanyId: first, companyId: second,
    positions: ['1:b3'], accepted: [newFact], excluded: [] }
  assert.equal((await api.put(copy + '/company', { data: change })).status(), 400)
  assert.equal((await testApi(other).put(copy + '/company', { data: change })).status(), 404)
  assert.deepEqual(await get(copy), initialCopy)
  await button('사본 지원회사 변경').click()
  const dialog = page.getByRole('dialog', { name: '사본 지원회사 변경' })
  await dialog.getByLabel('보존 · 본문만 변경').check()
  await dialog.locator('select').selectOption(String(first))
  for (const [name, message] of [['미연결', 'ChatGPT 연결이 없어요.'], ['사용한도', 'ChatGPT 사용 한도에 도달했어요.']]) {
    await dialog.getByRole('button', { name: name + ' 선택' }).click()
    await dialog.getByText('공고 분석 및 소재 추천').click()
    await dialog.getByText(message, { exact: false }).waitFor()
    assert.equal(await dialog.getByText('적용하고 선택 위치 재생성').isDisabled(), true)
    assert.deepEqual(await get(copy), initialCopy)
  }
  await dialog.getByRole('button', { name: '검색 회사 선택' }).click()
  await dialog.getByText('공고 분석 및 소재 추천').click()
  await dialog.getByText('추천 선택', { exact: true }).click()
  assert.equal(await dialog.getByRole('checkbox').count(), 2)
  await dialog.getByRole('checkbox').first().check()
  if (process.env.CATCHUP_COPY_SCREENSHOT) await dialog.screenshot({ path: process.env.CATCHUP_COPY_SCREENSHOT })
  const accepted = page.waitForResponse(res => res.url().endsWith(copy + '/generation-jobs') && res.request().method() === 'POST')
  await dialog.getByText('적용하고 선택 위치 재생성').click()
  const response = await accepted
  const input = response.request().postDataJSON()
  assert.equal(input.scope, 'SELECTED')
  assert.equal(input.regeneration_mode, 'BODY')
  assert.deepEqual(input.targets, [{ page_number: 1, block_id: 1 }])
  assert.match(input.instructions, /검색/)
  assert.ok(response.ok(), await response.text())
  const jobPath = '/api/generation-jobs/' + (await response.json()).response.job_id
  let job
  for (let attempt = 0; attempt < 80; attempt++) {
    job = await get(jobPath)
    if (['SUCCEEDED', 'FAILED'].includes(job.status)) break
    await page.waitForTimeout(100)
  }
  assert.equal(job.status, 'SUCCEEDED', JSON.stringify(job))
  const changed = await get(copy)
  assert.equal((await api.put(copy + '/company', { data: change })).status(), 409)
  const jobs = copy + '/generation-jobs'
  assert.equal((await api.post(jobs, { data: { ...input, expected_updated_at: initialCopy.updated_at } })).status(), 409)
  assert.equal(changed.pages[0].blocks[0].materials.company_id, second)
  assert.deepEqual(changed.pages[0].blocks[0].materials.source_ids, [newFact])
  assert.deepEqual(changed.pages[0].blocks.slice(1), original.pages[0].blocks.slice(1))
  assert.deepEqual(changed.template_structure, original.template_structure)
  assert.equal(changed.bodies.find(body => body.block_id === 1).content, '검색 구현')
  const untouched = doc => doc.bodies.filter(body => body.block_id !== 1)
  assert.deepEqual(untouched(changed), untouched(original))
  assert.deepEqual(changed.writing_plan.sections['1:b1'].sourceIds, [newFact])
  const limited = { ...input, expected_updated_at: changed.updated_at, instructions: '한도초과' }
  const failure = await request('POST', jobs, limited)
  for (let attempt = 0; attempt < 100; attempt++) {
    const failed = await get('/api/generation-jobs/' + failure.job_id)
    if (failed.status === 'FAILED') break
    await page.waitForTimeout(100)
  }
  assert.equal((await get('/api/generation-jobs/' + failure.job_id)).status, 'FAILED')
  assert.equal((await api.post(jobs, { data: limited })).status(), 403)
  assert.deepEqual(await get(copy), changed)
  const latest = (await get(copy + '/versions')).items[0]
  const manual = await request('PATCH', copy + '/bodies', { guid_type: 'RESUME', expected_updated_at: changed.updated_at,
    bodies: [{ page_number: 1, block_id: 1, content: '직접 수정' }] })
  assert.ok((await get(copy)).bodies.some(body => body.content === '직접 수정'))
  await request('POST', copy + '/versions/' + latest.version_id + '/restore', { expected_updated_at: manual.updated_at })
  const restored = await get(copy)
  assert.deepEqual(restored.bodies, changed.bodies)
  await request('PUT', '/api/sources/' + newFact, { source_type: 'EXPERIENCE', name: '검색 수정',
    title: '검색', contribution: '검색 색인 개선', attachment_ids: [] })
  const pending = await get(copy)
  assert.deepEqual(pending.bodies, restored.bodies)
  assert.deepEqual(Object.keys(pending.changed_facts), [String(newFact)])
  await page.goto('/')
  await button('내 문서').click()
  await button(title + ' 사본').click()
  await button('소스 #' + newFact + ' 변경 확인').click()
  await page.getByText('검색 색인 개선', { exact: true }).waitFor()
  const blocked = await api.post(jobs, { data: { ...input, expected_updated_at: pending.updated_at } })
  assert.equal(blocked.status(), 409)
  assert.equal((await blocked.json()).error, 'COPY_SOURCE_CHANGED')
  assert.equal((await api.post(copy + '/writing-plan')).status(), 409)
  const acceptAgain = { ...change, previousCompanyId: second, companyId: first,
    positions: ['1:b1'], updatedAt: pending.updated_at }
  assert.equal((await api.put(copy + '/company', { data: acceptAgain })).status(), 409)
  const approvalPath = copy + '/facts/' + newFact
  const approval = approvalPath + '?updated_at=' + pending.updated_at + '&source_updated_at='
  assert.equal((await testApi(other).put(approval + pending.changed_facts[newFact])).status(), 404)
  assert.equal((await api.put(approval + stale)).status(), 409)
  assert.deepEqual(await get(copy), pending)
  if (process.env.CATCHUP_COPY_SCREENSHOT) {
    await page.locator('section.document-materials').filter({ hasText: '변경된 사실 소스 검토' })
      .screenshot({ path: process.env.CATCHUP_COPY_SCREENSHOT + '.review.png' })
  }
  const approvedResponse = page.waitForResponse(res => res.url().includes(approvalPath + '?'))
  await button('이 소스만 사본에 반영').click()
  assert.equal((await approvedResponse).status(), 200)
  const approved = await get(copy)
  assert.equal(approved.changed_facts, undefined)
  assert.deepEqual(approved.bodies, restored.bodies)
  const refreshedJob = await request('POST', jobs, { ...input, expected_updated_at: approved.updated_at })
  for (let attempt = 0; attempt < 100; attempt++) {
    const refreshed = await get('/api/generation-jobs/' + refreshedJob.job_id)
    if (refreshed.status === 'SUCCEEDED') break
    assert.notEqual(refreshed.status, 'FAILED', JSON.stringify(refreshed))
    await page.waitForTimeout(100)
  }
  const regenerated = await get(copy)
  assert.equal(regenerated.bodies.find(body => body.block_id === 1).content, '검색 색인 개선')
  assert.deepEqual(untouched(regenerated), untouched(original))
  const reverted = await request('POST', copy + '/versions/' + latest.version_id + '/restore',
    { expected_updated_at: regenerated.updated_at })
  assert.deepEqual(reverted.changed_facts, pending.changed_facts)
  assert.deepEqual(reverted.bodies, restored.bodies)
  await request('DELETE', '/api/sources/' + newFact)
  const detached = await get(copy)
  assert.deepEqual(detached.pages[0].blocks[0].materials.source_ids, [])
  assert.deepEqual(detached.bodies, changed.bodies)
  assert.deepEqual(detached.writing_plan.sections['1:b1'].sourceIds, [])
  const restoredAgain = await request('POST', copy + '/versions/' + latest.version_id + '/restore',
    { expected_updated_at: detached.updated_at })
  assert.deepEqual(restoredAgain.pages[0].blocks[0].materials.source_ids, [])
  await request('DELETE', copy)
  assert.deepEqual(await get(path), original)
  assert.deepEqual(await get(path + '/versions'), versions)
})

for (const preserve of [true, false]) test('사본의 선택 영역 재생성 · 디자인 보존 ' + preserve, {
  skip: process.env.CATCHUP_COPY_FIXTURE !== '1',
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  t.after(() => browser.close())
  const page = await browser.newPage({ baseURL: CATCHUP_BROWSER_URL })
  page.setDefaultTimeout(8000)
  await loginFixture(page)
  const api = testApi(page)
  async function request(path, data) {
    const response = await api.fetch(path, data ? { method: 'POST', data } : {})
    assert.ok(response.ok(), await response.text())
    return (await response.json()).response
  }
  const company = name => request('/api/sources', { source_type: 'TARGET_COMPANY', name, company_name: name, content: name })
  const old = await company('정산')
  await company('검색 회사')
  await request('/api/sources', { source_type: 'EXPERIENCE', name: '검색', title: '검색', contribution: '검색 구현' })
  const title = '디자인 지원서'
  const blocks = [1, 2].map(id => ({ id, type: 'TEXT', title: '경험 ' + id,
    placement: { row: 1 + (id - 1) * 4, column: 1, column_span: 12, row_span: 4 } }))
  const style = { fontSize: 11, bold: false, color: '#223344' }
  const design = { commonStyle: { body: style, heading: style, subheading: style, gap: 3, radius: 2,
    accentColor: '#335599', dividerColor: '#bbbbbb', cardColor: '#eeeeee' },
    designBrief: '정돈된 구성', designAnalysis: '남색 제목', blocks: {} }
  for (const { id } of blocks) {
    design.blocks[id] = { x: 5, y: (id - 1) * 80, width: 165, height: 70, zIndex: id, mode: id === 1 ? 'AI' : 'MANUAL',
      areas: [{ id: 'a0', name: '요약', ratio: 1 }], content: [
        { id: 'fixed', type: 'TEXT', text: '고정 문구' },
        { id: 'texta0', areaId: 'a0', type: 'TEXT', role: 'body', align: 'CENTER', text: '비공개본문',
          runs: [{ ...style, bold: true, text: '비공개본문' }] },
      ] }
  }
  const template = await request('/api/templates', {
    title, document_type: 'PORTFOLIO', structure: { pages: [{ orientation: 'PORTRAIT', blocks, design }] },
  })
  const guide = await request('/api/documents', { title, template_id: template.template_id,
    guid_type: 'PORTFOLIO', pages: [{ page_number: 1, blocks: blocks.map(block => ({
      block_id: block.id, materials: { company_id: old.sourceId, source_ids: [] },
    })) }] })
  const path = '/api/documents/' + guide.guid_id
  const original = await request(path)
  await page.goto('/')
  const button = name => page.getByRole('button', { name, exact: true })
  await button('내 문서').click()
  await button(title + ' 복제').click()
  await button('사본 지원회사 변경').click()
  const dialog = page.getByRole('dialog', { name: '사본 지원회사 변경' })
  await dialog.getByLabel(preserve ? '보존 · 본문만 변경' : '선택 블록 디자인도 변경').check()
  await dialog.locator('select').selectOption(String(old.sourceId))
  await dialog.getByRole('button', { name: '검색 회사 선택' }).click()
  await dialog.getByText('공고 분석 및 소재 추천').click()
  await dialog.getByText('추천 선택', { exact: true }).click()
  await dialog.getByRole('checkbox').check()
  const receipt = page.waitForResponse(res => res.url().endsWith('/generation-jobs') && res.request().method() === 'POST')
  await dialog.getByText('적용하고 선택 위치 재생성').click()
  const response = await receipt
  assert.ok(response.ok(), await response.text())
  const data = response.request().postDataJSON()
  assert.equal(data.regeneration_mode, preserve ? 'BODY' : 'BLOCKS')
  assert.deepEqual(data.targets, [{ page_number: 1, block_id: 1, ...(preserve && { area_ids: ['a0'] }) }])
  const jobPath = '/api/generation-jobs/' + (await response.json()).response.job_id
  for (let attempt = 0; attempt < 100; attempt++) {
    const job = await request(jobPath)
    if (job.status === 'SUCCEEDED' || job.status === 'FAILED') {
      assert.equal(job.result?.application_status, 'APPLIED', JSON.stringify(job))
      break
    }
    await page.waitForTimeout(100)
  }
  const copy = await request(new URL(response.url()).pathname.replace('/generation-jobs', ''))
  const result = copy.template_structure.pages[0].design.blocks
  assert.deepEqual(result[2], design.blocks[2])
  assert.deepEqual(result[1].content[0], design.blocks[1].content[0])
  assert.equal(result[1].content[1].text, '검색 구현')
  assert.equal(result[1].content[1].align, preserve ? 'CENTER' : 'RIGHT')
  if (preserve) {
    design.blocks[1].content[1].text = '검색 구현'
    design.blocks[1].content[1].runs[0].text = '검색 구현'
    assert.deepEqual(result[1], { ...design.blocks[1], overflowLines: 0 })
  }
  assert.deepEqual(await request(path), original)
})

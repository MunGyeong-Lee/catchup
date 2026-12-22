const assert = require('node:assert/strict')
const { randomUUID } = require('node:crypto')
const { test } = require('node:test')
const { setTimeout: delay } = require('node:timers/promises')
const { loginFixture, testApi } = require('./account.cjs')

const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM } = process.env

// WRITING_STYLE 입력 별칭부터 검증한다. 기존 행의 ID 보존은 DB 이관 테스트가 담당한다.
test('applies a legacy style to a fresh draft and persists an individual generated field', {
  skip: process.env.CATCHUP_RUN_LIVE_EDITABLE !== '1', timeout: 600000,
}, async t => {
  assert.ok(CATCHUP_BROWSER_URL && CATCHUP_PLAYWRIGHT_MODULE, 'Set CATCHUP_BROWSER_URL and CATCHUP_PLAYWRIGHT_MODULE')
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  t.after(() => browser.close())
  const page = await browser.newPage({ viewport: { width: 1440, height: 1050 } })
  page.setDefaultTimeout(12000)
  await loginFixture(page, { connected: true })
  const api = testApi(page)
  async function request(path, data) {
    const response = await api.fetch('/api/' + path, data ? { method: 'POST', data } : {})
    assert.ok(response.ok(), path + ' HTTP ' + response.status())
    return (await response.json()).response
  }
  assert.ok((await request('ai/connection')).generationAvailable, 'Connect the isolated test account to ChatGPT')
  assert.equal((await request('sources?page_number=1&page_size=1')).totalElements, 0, 'Use an empty test account')
  const title = '정산 설계 ' + randomUUID().slice(0, 8)
  const style = await request('sources', { source_type: 'WRITING_STYLE', name: '이전 문체', content: '결론부터 간결하게 씁니다.' })
  const reference = await request('sources/' + style.sourceId)
  assert.equal(reference.sourceType, 'REFERENCE')
  assert.equal(reference.sourceId, style.sourceId)
  assert.deepEqual(reference.referenceScopes, ['WRITING_STYLE'])
  const analysis = await api.put('/api/sources/' + style.sourceId + '/analysis', { data: {
    style: '결론부터 간결하게 씁니다.', layout: '', sequence: '', size: '', color: '',
  } })
  assert.equal(analysis.status(), 200)
  const experience = await request('sources', { source_type: 'EXPERIENCE', name: '정산', title: '정산 프로젝트',
    organization: '정산팀', contribution: '정산 배치 재처리 구현', outcome: '실패 건수 30% 감소' })
  const certificate = await request('sources', { source_type: 'CERTIFICATION', name: '자격증',
    certificate_name: 'SQLD', issued_on: '2024-06-21' })
  const allowed = new Set([experience.sourceId, certificate.sourceId])
  const button = name => page.getByRole('button', { name, exact: true })
  await page.goto(CATCHUP_BROWSER_URL)
  await button('내 문서').click()
  await button('문서 만들기').click()
  await page.getByLabel('작성 요청 (선택)').fill('정산 설계 프로젝트와 자격증을 각각 작성해 주세요.')
  await button('고급 설정').click()
  await page.getByLabel('문서 제목').fill(title)
  await page.getByRole('group', { name: '문체 및 어투', exact: true }).getByRole('button', { name: '이전 문체 선택' }).click()
  const [draft, receipt] = await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/documents/drafts'), { timeout: 120000 }),
    page.waitForResponse(r => r.url().endsWith('/generation-jobs') && r.request().method() === 'POST', { timeout: 240000 }),
    button('바로 생성').click(),
  ])
  assert.equal(draft.status(), 201)
  assert.equal(draft.request().postDataJSON().writing_style.source_id, style.sourceId)
  const path = 'documents/' + (await draft.json()).response.guid_id
  assert.equal(receipt.status(), 202)
  assert.ok(receipt.url().endsWith('/' + path + '/generation-jobs'))
  const jobId = (await receipt.json()).response.job_id
  let result
  for (let attempt = 0; attempt < 300; attempt++) {
    const job = await request('generation-jobs/' + jobId)
    assert.notEqual(job.status, 'FAILED')
    if (job.result) {
      result = job.result
      break
    }
    await delay(1000)
  }
  assert.equal(result?.application_status, 'APPLIED')
  const detail = await request(path)
  assert.ok(detail.writing_plan.flow.trim())
  const populated = result.drafts.filter(item => item.content.trim())
  assert.ok(populated.length)
  for (const item of populated) {
    const { page_number: pageNumber, block_id: blockId } = item.target
    const section = detail.writing_plan.sections[pageNumber + ':b' + blockId]
    const position = detail.pages[pageNumber - 1].blocks.find(block => block.block_id === blockId)
    assert.equal(position.writing_style.source_id, style.sourceId)
    assert.ok(detail.bodies.some(body => body.page_number === pageNumber && body.block_id === blockId && body.content.trim()))
    assert.deepEqual(Object.keys(item.source_facts).map(Number).sort(), [...item.source_ids].sort())
    assert.ok(item.source_ids.length && item.source_ids.every(id => allowed.has(id) && section.sourceIds.includes(id)))
  }
  const design = detail.template_structure.pages[0].design
  assert.doesNotMatch(JSON.stringify(design), /data:image/)
  await button(title).click()
  const blockId = String(populated[0].target.block_id)
  const block = page.locator('.freeform-block[data-block-id="' + blockId + '"]')
  assert.ok(design.blocks[blockId].content.length)
  await block.dblclick()
  const editor = page.getByRole('textbox', { name: '블록 본문 편집' })
  const fields = editor.locator('p, [data-card-field]').filter({ hasText: /\S/ })
  const field = fields.first()
  await field.waitFor()
  const otherFields = (await fields.allTextContents()).slice(1)
  await field.click()
  await field.evaluate(element => window.getSelection().selectAllChildren(element))
  const edit = '검토 완료 ' + randomUUID().slice(0, 8)
  await page.keyboard.insertText(edit)
  await button('편집 완료').click()
  const [saved] = await Promise.all([
    page.waitForResponse(r => r.url().endsWith(path + '/design')), button('가이드 저장').click(),
  ])
  assert.equal(saved.status(), 200)
  await page.reload()
  await block.getByText(edit).waitFor()
  for (const text of otherFields) assert.ok((await block.textContent()).includes(text))
  const updated = await request(path)
  const blocks = updated.template_structure.pages[0].design.blocks
  assert.ok(JSON.stringify(blocks[blockId].content).includes(edit))
  for (const [id, original] of Object.entries(design.blocks)) {
    if (id !== blockId) assert.deepEqual(blocks[id].content, original.content)
  }
})

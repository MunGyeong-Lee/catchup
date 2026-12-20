const assert = require('node:assert/strict')
const { randomUUID } = require('node:crypto')
const { writeFile } = require('node:fs/promises')
const { join } = require('node:path')
const { test } = require('node:test')
const { CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM, CATCHUP_BROWSER_URL, CATCHUP_EXPORT_ARTIFACTS } = process.env

// Uses the connected plan. Run only on a disposable database and with synthetic inputs.
test('generates a portfolio across pages and keeps the reference out of the content', {
  skip: process.env.CATCHUP_PORTFOLIO_LIVE !== '1', timeout: 600000,
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  const page = await browser.newPage({ baseURL: CATCHUP_BROWSER_URL, viewport: { width: 1440, height: 1000 } })
  const button = name => page.getByRole('button', { name, exact: true })
  const title = '포트폴리오 연동 ' + randomUUID().slice(0, 8)
  const tasks = [
    ['나래 프로젝트 개요', '나래 주문 서비스에서 백엔드 개발을 담당했다. 2025년 3월부터 6월까지 API 병목을 조사했다.', '역할과 과제만 한 문장으로 소개하세요.'],
    ['나래 병목 해결', '나래 주문 서비스에서 중복 조회를 없애고 캐시를 도입했다.', '문제 해결 과정에 집중하고 소개와 결과 수치는 반복하지 마세요.'],
    ['나래 성과', '나래 주문 서비스의 조회 시간이 820ms에서 230ms로 단축됐다.', '수치 820ms와 230ms를 반드시 개선 전과 후 두 개 항목의 성과 카드로만 표현하세요.'],
    ['별도 프로젝트 소담', '소담의 검색 성공률은 93%다.', '직접 작성한 다른 프로젝트의 수치입니다.'],
  ]
  const pages = [0, 1].map(index => {
    const blocks = tasks.slice(index * 2, index * 2 + 2).map(([name], position) => ({
      id: index * 2 + position + 1, type: 'TEXT', title: name,
      placement: { row: position * 7 + 1, column: 1, row_span: 6, column_span: 12 },
    }))
    return { orientation: 'PORTRAIT', blocks, design: {
      margins: { top: 15, bottom: 15, left: 15, right: 15 },
      blocks: Object.fromEntries(blocks.map(({ id }, position) => [id, {
        x: 5, y: position * 110 + 5, width: 170, height: 95, zIndex: position, mode: id === 4 ? 'MANUAL' : 'AI',
        ...(id === 4 ? { content: [{ type: 'TEXT', id: 'fixed', text: tasks[3][1] }] } : {
          areas: [{ id: 'body', ratio: 1, name: '본문', material: tasks[id - 1][1], guidelines: tasks[id - 1][2] }],
          content: [], designRequest: id === 3 ? '성과 카드 한 개를 가로로 배치해 주세요.' : '',
        }),
      }])),
    } }
  })
  let templatePath
  let path
  async function request(method, url, data) {
    const response = await page.request.fetch(url, { method, data })
    const result = await response.json()
    assert.ok(response.ok(), JSON.stringify(result))
    return result.response
  }
  t.after(async () => {
    try {
      if (path) await request('DELETE', path)
      if (templatePath) await request('DELETE', templatePath)
    } finally {
      await browser.close()
    }
  })
  const template = await request('POST', '/api/templates', { document_type: 'PORTFOLIO', title, structure: { pages } })
  templatePath = '/api/templates/' + template.template_id
  const guide = await request('POST', '/api/documents', {
    template_id: template.template_id, guid_type: 'PORTFOLIO', title,
    pages: pages.map((entry, index) => ({ page_number: index + 1, blocks: entry.blocks.map(({ id }) => ({ block_id: id })) })),
  })
  path = '/api/documents/' + guide.guid_id
  const sample = await browser.newPage({ viewport: { width: 700, height: 400 } })
  await sample.setContent('<style>body{border-top:18px solid teal;padding:32px;font:30px sans-serif}</style><h1>ORCHID-789</h1><p>샘플 인물 이가람 · 전환율 79%</p>')
  for (const [name, mimeType, buffer] of [
    ['design.png', 'image/png', await sample.screenshot()],
    ['sample.pdf', 'application/pdf', await sample.pdf({ printBackground: true })],
  ]) {
    const uploaded = await page.request.post(path + '/references', { multipart: { file: { name, mimeType, buffer } } })
    assert.ok(uploaded.ok(), String(uploaded.status()))
  }
  await sample.close()
  await page.goto('/')
  await button('가이드 목록').click()
  await button(title).click()
  await page.getByLabel('디자인 요청사항', { exact: true }).fill('제목은 네이비 #142A50, 본문은 11pt. 참고 자료처럼 여백을 넓게 사용하세요.')
  const [accepted] = await Promise.all([
    page.waitForResponse(response => response.url().endsWith(path + '/generation-jobs')),
    button('전체 생성').click({ timeout: 15000 }),
  ])
  const result = await accepted.json()
  assert.equal(accepted.status(), 202, JSON.stringify(result))
  const jobId = result.response.job_id
  t.diagnostic('접수 ' + jobId)
  const final = await page.waitForResponse(async response => {
    if (!response.url().endsWith('/generation-jobs/' + jobId)) return false
    const job = (await response.json()).response
    return ['SUCCEEDED', 'FAILED'].includes(job?.status)
  }, { timeout: 540000 })
  const job = (await final.json()).response
  assert.equal(job.status, 'SUCCEEDED', JSON.stringify(job.failure))
  assert.equal(job.result.application_status, 'APPLIED')
  const saved = await request('GET', path)
  if (CATCHUP_EXPORT_ARTIFACTS) await writeFile(join(CATCHUP_EXPORT_ARTIFACTS, 'portfolio.json'), JSON.stringify(saved))
  const design = saved.template_structure.pages.map(item => item.design)
  assert.deepEqual(design[0].commonStyle, design[1].commonStyle)
  assert.equal(design[0].commonStyle.heading.color.toUpperCase(), '#142A50')
  assert.deepEqual(design[1].blocks[4], pages[1].design.blocks[4])
  assert.equal(saved.bodies.length, 3)
  const text = saved.bodies.map(item => item.content).join('\n')
  assert.match(text, /820/)
  assert.match(text, /230/)
  assert.doesNotMatch(text, /93%|79%|이가람|소담|ORCHID/i)
  assert.ok(design[1].blocks[3].content.some(item => item.type === 'METRIC_CARD'))
  assert.deepEqual((await request('GET', templatePath)).structure.pages[0].design.blocks[1].content, [])
  for (const format of ['PDF', 'DOCX', 'JPG']) {
    const exported = await page.request.post(path + '/export', { data: { format } })
    assert.equal(exported.status(), 200)
    if (CATCHUP_EXPORT_ARTIFACTS) await writeFile(join(CATCHUP_EXPORT_ARTIFACTS,
      'portfolio.' + (format === 'JPG' ? 'zip' : format.toLowerCase())), await exported.body())
  }
})

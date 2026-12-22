const assert = require('node:assert/strict')
const { test } = require('node:test')
const { loginFixture, testApi } = require('./account.cjs')

const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM, CATCHUP_EXTRACTION_FIXTURE } = process.env
const skip = !(CATCHUP_BROWSER_URL && CATCHUP_PLAYWRIGHT_MODULE && CATCHUP_CHROMIUM && CATCHUP_EXTRACTION_FIXTURE)

// Disposable Spring + fake provider. Image widths 501–503 identify the three samples,
// 504–506 simulate usage limit, disconnected account and malformed output.
async function workspace(t) {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  t.after(() => browser.close())
  const page = await browser.newPage({ baseURL: CATCHUP_BROWSER_URL })
  page.setDefaultTimeout(6000)
  await loginFixture(page)
  await page.goto('/')
  const api = testApi(page)
  const button = name => page.getByRole('button', { name, exact: true })
  async function open() {
    await button('소스 등록').click()
    await button('문서에서 등록').click()
  }
  async function sample(width, text) {
    const image = await page.evaluate(({ width, text }) => {
      const canvas = document.createElement('canvas')
      canvas.width = width
      canvas.height = 180
      const context = canvas.getContext('2d')
      context.fillStyle = 'white'
      context.fillRect(0, 0, width, 180)
      context.fillStyle = 'black'
      context.font = '20px sans-serif'
      context.fillText(text, 20, 80)
      return canvas.toDataURL().split(',')[1]
    }, { width, text })
    await page.locator('input[type=file]').setInputFiles({
      name: text + '.png', mimeType: 'image/png', buffer: Buffer.from(image, 'base64'),
    })
  }
  async function list() {
    const result = await api.fetch('/api/sources?page_number=1&page_size=50', {})
    return (await result.json()).response.items
  }
  return { page, api, button, open, sample, list }
}

test('이력서 원본과 기존 이력을 대조하고 유형 변경 후 선택 등록한다', { skip }, async t => {
  const { page, api, button, open, sample, list } = await workspace(t)
  assert.equal((await api.post('/api/sources', { data: {
    source_type: 'CAREER_HISTORY', name: '기존', organization: 'BLUE-LAB', history_type: 'WORK', start_month: '2020-01',
  } })).status(), 201)
  await open()
  await sample(501, '이력서 Blue Lab 2020-01')
  await button('정보 추출하기').click()
  await page.getByText('기존 소스와 중복 가능').waitFor()
  await page.getByText('근거 문구 · Blue Lab 2020-01').waitFor()
  assert.ok(await page.getByAltText('문서 원본').evaluate(image => image.naturalWidth === 501))
  if (process.env.CATCHUP_EXTRACTION_SCREENSHOT) {
    await page.screenshot({ path: process.env.CATCHUP_EXTRACTION_SCREENSHOT, fullPage: true })
  }
  await page.getByLabel('소속명').fill('New Lab')
  await page.getByText('기존 소스와 중복 가능').waitFor({ state: 'hidden' })
  await page.getByLabel('후보 유형').selectOption('OTHER_TEXT')
  await page.getByLabel('본문').fill('문서 검토')
  await page.getByLabel('1. 기타 등록').check()
  await button('선택 등록 (1)').click()
  await page.getByText('저장했어요.').waitFor()
  await page.getByText('개발', { exact: true }).first().waitFor()
  assert.deepEqual((await list()).map(item => item.sourceType), ['OTHER_TEXT', 'CAREER_HISTORY'])
})

test('자기소개서의 후보 간 중복, 부분 실패 수정 후 개별 재시도와 성공분 보존', { skip }, async t => {
  const { page, button, open, sample, list } = await workspace(t)
  await open()
  await sample(502, '자기소개서 검색 API 구현')
  await button('정보 추출하기').click()
  await page.getByText('근거 문구 · 검색 API 구현').first().waitFor()
  assert.equal(await page.getByText('다른 후보와 중복 가능').count(), 2)
  await page.getByLabel('경험 제목').last().fill('검색 화면')
  assert.equal(await page.getByText('다른 후보와 중복 가능').count(), 0)
  await page.getByLabel('1. 경험 등록').check()
  await page.getByLabel('2. 경험 등록').check()
  await button('선택 등록 (2)').click()
  await page.getByText('내가 한 일 · 필수 입력 항목입니다.').waitFor()
  assert.equal((await list()).length, 1)
  await page.getByLabel('내가 한 일').last().fill('화면 구현')
  await button('이 항목 다시 등록').click()
  await button('소스 등록').waitFor()
  assert.deepEqual((await list()).map(item => item.name).sort(), ['검색', '검색2'])
})

test('포트폴리오 두 목적에서 자격증만 선택하고 참고 전용은 추출을 생략한다', { skip }, async t => {
  const { page, button, open, sample, list } = await workspace(t)
  let calls = 0
  page.on('request', request => { if (request.url().endsWith('/sources/extract')) calls++ })
  await open()
  await page.getByLabel('디자인·작성 참고').check()
  await sample(503, '포트폴리오 SQLD 2023-01-02')
  await button('정보 추출하기').click()
  await page.getByText('근거 문구 · SQLD 2023-01-02').waitFor()
  await page.getByLabel('2. 레퍼런스 등록').waitFor()
  await page.getByLabel('1. 자격증 등록').check()
  await button('선택 등록 (1)').click()
  await button('소스 등록').waitFor()
  assert.deepEqual((await list()).map(item => item.sourceType), ['CERTIFICATION'])
  await open()
  await page.getByLabel('정보 추출', { exact: true }).uncheck()
  await page.getByLabel('디자인·작성 참고').check()
  await sample(503, '포트폴리오 SQLD 2023-01-02')
  await button('참고 자료 검토').click()
  await page.getByLabel('1. 레퍼런스 등록').check()
  await button('선택 등록 (1)').click()
  await button('소스 등록').waitFor()
  const items = await list()
  assert.deepEqual(items.map(item => item.sourceType), ['REFERENCE', 'CERTIFICATION'])
  assert.equal(items[0].hasAttachments, true)
  assert.equal(calls, 1)
})

test('한도, 미연결, 잘못된 응답과 검토 취소는 수동 입력과 기존 소스를 보존한다', { skip }, async t => {
  const { page, api, button, open, sample, list } = await workspace(t)
  await api.post('/api/sources', { data: { name: '기존', source_type: 'OTHER_TEXT', content: '보존' } })
  const before = await list()
  await open()
  let calls = 0
  page.on('request', request => { if (request.url().endsWith('/sources/extract')) calls++ })
  for (const [width, message] of [[504, '사용량'], [505, '연결'], [506, '유효한 사실 후보']]) {
    await sample(width, '오류')
    await button('정보 추출하기').click()
    await page.getByRole('alert').filter({ hasText: message }).waitFor()
    assert.equal(await button('직접 입력').isEnabled(), true)
  }
  assert.equal(calls, 3)
  await sample(501, '이력서 Blue Lab 2020-01')
  await button('정보 추출하기').click()
  await page.getByLabel('1. 이력 등록').check()
  await button('등록 취소').click()
  await button('계속 작업').click()
  assert.equal(await page.getByLabel('1. 이력 등록').isChecked(), true)
  await button('등록 취소').click()
  await button('나가기').click()
  await button('소스 등록').waitFor()
  assert.deepEqual(await list(), before)
})

test('두 목적을 함께 저장하면 사실에는 첨부가 없고 레퍼런스에만 원본이 연결된다', { skip }, async t => {
  const { page, button, open, sample, list } = await workspace(t)
  await open()
  await page.getByLabel('디자인·작성 참고').check()
  await sample(503, '포트폴리오 SQLD 2023-01-02')
  await button('정보 추출하기').click()
  await page.getByLabel('1. 자격증 등록').check()
  await page.getByLabel('2. 레퍼런스 등록').check()
  assert.equal((await list()).length, 0)
  await button('선택 등록 (2)').click()
  await button('소스 등록').waitFor()
  assert.deepEqual((await list()).map(item => [item.sourceType, item.hasAttachments]),
    [['REFERENCE', true], ['CERTIFICATION', false]])
})

test('서버는 파일 크기와 실제 형식을 검사하며 수동 초안을 유지한다', { skip }, async t => {
  const { page, api, button, list } = await workspace(t)
  for (const [bytes, status] of [[32, 400], [20 * 1024 * 1024 + 1, 413]]) {
    const response = await api.post('/api/sources/extract', { multipart: {
      file: { name: 'sample.png', mimeType: 'image/png', buffer: Buffer.alloc(bytes) },
    } })
    assert.equal(response.status(), status)
  }
  await button('소스 등록').click()
  await page.locator('#name').fill('기존 초안')
  await button('문서에서 등록').click()
  await page.locator('input[type=file]').setInputFiles({
    name: 'sample.png', mimeType: 'image/png', buffer: Buffer.alloc(32),
  })
  await button('정보 추출하기').click()
  await page.getByRole('alert').filter({ hasText: '형식' }).waitFor()
  await button('직접 입력').click()
  assert.equal(await page.locator('#name').inputValue(), '기존 초안')
  assert.equal((await list()).length, 0)
})

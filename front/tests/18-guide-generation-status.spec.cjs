const assert = require('node:assert/strict')
const { randomUUID } = require('node:crypto')
const { test } = require('node:test')
const examples = require('../../back/src/test/resources/contracts/generation-job-status-examples.json')

const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM } = process.env
const configured = CATCHUP_BROWSER_URL && CATCHUP_PLAYWRIGHT_MODULE && CATCHUP_CHROMIUM

// Run against Vite. All API requests, including generation, stay inside the browser fixture.
async function openGuide(t, handleRequest, handleConnection, readJob = () => examples.applied.body.response) {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  t.after(() => browser.close())
  const page = await browser.newPage()
  page.setDefaultTimeout(5000)
  const guide = {
    guid_id: 42, title: '테스트 가이드', guid_type: 'COVER_LETTER', updated_at: '2026-12-15T10:00:00Z',
    template_structure: { pages: [{ heading_id: 1, paragraph_ids: [9] }] },
    pages: [{ page_number: 1, question: '질문', paragraphs: [{ paragraph_id: 9 }] }],
    bodies: [{ page_number: 1, paragraph_id: 9, content: '원본' }],
  }
  const button = name => page.getByRole('button', { name, exact: true })
  let opened = false
  await page.route('**/api/**', async route => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    const respond = (response, status = 200) => route.fulfill({ status, json: { error: null, response } })
    if (path === '/api/documents') return respond({ items: [guide], pageNumber: 1, totalPages: 1 })
    if (path === '/api/sources') return respond({ items: [] })
    if (path === '/api/ai/connection') {
      return handleConnection ? handleConnection(request, respond) : respond(null, 503)
    }
    if (path === '/api/documents/42/generation-jobs') return respond({ job_id: randomUUID() }, 202)
    if (path.startsWith('/api/generation-jobs/')) {
      return respond({ ...readJob(), job_id: path.split('/').pop() })
    }
    if (!opened) return respond(guide)
    return handleRequest({ request, respond, guide })
  })
  await page.goto(CATCHUP_BROWSER_URL)
  await button('가이드 목록').click()
  await button(guide.title).click()
  await button('문단 1').click()
  opened = true
  return { page, button, body: page.getByRole('textbox', { name: '본문', exact: true }) }
}

const options = { timeout: 20000, skip: configured ? false : 'Configure the frontend, Playwright and Chromium' }

test('editing during APPLIED refresh aborts the read and requires confirmation even after a failed reload', options, async t => {
  const started = Promise.withResolvers()
  const release = Promise.withResolvers()
  let refreshCount = 0
  const { page, button, body } = await openGuide(t, async ({ respond, guide }) => {
    refreshCount += 1
    if (refreshCount === 1) {
      started.resolve()
      await release.promise
    } else if (refreshCount === 2) return respond(null, 500)
    guide.bodies[0].content = '서버 초안'
    return respond(guide)
  })
  await button('선택 생성').click()
  await started.promise
  await body.fill('작성 중')
  release.resolve()
  await button('다시 불러오기').click()
  await button('계속 수정').click()
  assert.equal(await body.inputValue(), '작성 중')
  await button('다시 불러오기').click()
  await button('입력 버리고 다시 불러오기').click()
  await page.getByText('서버에 반영된 가이드를 불러오지 못했어요.').waitFor()
  assert.equal(await body.inputValue(), '작성 중')
  await button('다시 불러오기').click()
  await button('입력 버리고 다시 불러오기').click()
  await page.waitForFunction(() => [...document.querySelectorAll('textarea')].some(field => field.value === '서버 초안'))
  assert.equal(await body.inputValue(), '서버 초안')
})

test('APPLIED during the post-PUT refresh waits for the saved detail and uses the latest version for PATCH', options, async t => {
  const savedAt = '2026-12-15T10:00:01.123456Z'
  const appliedAt = '2026-12-15T10:00:02.123456Z'
  const refreshing = Promise.withResolvers()
  const release = Promise.withResolvers()
  const versions = []
  let refreshCount = 0
  const { page, button, body } = await openGuide(t, async ({ request, respond, guide }) => {
    if (request.method() === 'PATCH') {
      versions.push(request.postDataJSON().expected_updated_at)
      return respond({ updated_at: savedAt })
    }
    if (request.method() === 'PUT') {
      guide.title = request.postDataJSON().title
      return respond(null)
    }
    refreshCount += 1
    if (refreshCount === 1) {
      refreshing.resolve()
      await release.promise
    }
    guide.updated_at = refreshCount === 1 ? savedAt : appliedAt
    guide.bodies[0].content = refreshCount === 1 ? '이전 본문' : '최신 본문'
    return respond(guide)
  })
  await body.fill('첫 변경')
  await page.getByRole('textbox', { name: '가이드 제목' }).fill('새 제목')
  await button('전체 생성').click()
  await page.getByText('생성한 초안을 가이드에 반영했어요.').waitFor()
  await refreshing.promise
  assert.equal(refreshCount, 1)
  release.resolve()
  await page.waitForFunction(() => [...document.querySelectorAll('textarea')].some(field => field.value === '최신 본문'))
  await body.fill('두 번째 변경')
  await button('가이드 저장').click()
  await page.getByText('가이드를 저장했어요.').waitFor()
  assert.deepEqual(versions, ['2026-12-15T10:00:00Z', appliedAt])
})

test('AI settings preserve manual edits and refresh generation access on return', options, async t => {
  let connected = false
  const writes = []
  const { page, button, body } = await openGuide(t, ({ request, respond }) => {
    writes.push(request.method())
    return respond({ updated_at: '2026-12-15T10:00:01Z' })
  }, (request, respond) => {
    if (request.method() === 'POST') connected = true
    return respond({
      connectionStatus: connected ? 'READY' : 'NOT_REGISTERED',
      operationStatus: connected ? 'SUCCEEDED' : 'IDLE',
      generationAvailable: connected,
    }, request.method() === 'POST' ? 202 : 200)
  })

  await button('AI 설정으로 이동').waitFor()
  assert.ok(await button('전체 생성').isDisabled())
  assert.ok(await button('선택 생성').isDisabled())
  await body.fill('직접 작성')
  await button('가이드 저장').click()
  await page.getByText('가이드를 저장했어요.').waitFor()
  await body.fill('저장 전 수정')
  await button('AI 설정으로 이동').click()
  await button('ChatGPT로 계속하기').click()
  await button('재인증').waitFor()
  await button('연결 해제').waitFor()
  await button('가이드 편집으로 돌아가기').click()
  await page.waitForSelector('button[value="SELECTED"]:enabled')
  assert.equal(await body.inputValue(), '저장 전 수정')
  assert.ok(await button('전체 생성').isEnabled())
  assert.equal(await button('AI 설정으로 이동').count(), 0)
  assert.deepEqual(writes, ['PATCH'])
})

test('usage limit keeps the account connected until a manual retry succeeds', options, async t => {
  let attempts = 0
  let limited = false
  const { page, button } = await openGuide(t, ({ respond, guide }) => respond(guide),
    (request, respond) => respond({
      connectionStatus: 'READY', operationStatus: 'IDLE', generationAvailable: !limited,
      ...(limited && { usageLimitReached: true }),
    }), () => {
      limited = ++attempts === 1
      return (limited ? examples.usage_limit_failure : examples.applied).body.response
    })
  await button('전체 생성').click()
  await button('전체 생성 재시도').waitFor()
  await button('AI 설정으로 이동').click()
  await page.getByText('연결됨 · ChatGPT 플랜 사용 권한이 있어요.').waitFor()
  await page.getByText(/최근 생성 요청에서 ChatGPT 사용 한도/).waitFor()
  await button('상태 새로고침').click()
  await page.getByText('연결 상태를 새로고침했어요.').waitFor()
  await button('가이드 편집으로 돌아가기').click()
  await button('선택 생성 재시도').waitFor()
  assert.equal(attempts, 1)
  await button('전체 생성 재시도').click()
  await page.getByText('생성한 초안을 가이드에 반영했어요.').waitFor()
  await page.waitForSelector('button[value="ALL"]:enabled')
  assert.ok(await button('전체 생성').isEnabled())
  assert.equal(await page.getByText(/최근 생성 요청에서 ChatGPT 사용 한도/).count(), 0)
  assert.equal(attempts, 2)
})

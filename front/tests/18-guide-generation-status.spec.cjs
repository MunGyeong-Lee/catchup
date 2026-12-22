const { mockAccount } = require('./account.cjs')
const assert = require('node:assert/strict')
const { randomUUID } = require('node:crypto')
const { test } = require('node:test')
const examples = require('../../back/src/test/resources/contracts/generation-job-status-examples.json')

const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM } = process.env
const configured = CATCHUP_BROWSER_URL && CATCHUP_PLAYWRIGHT_MODULE && CATCHUP_CHROMIUM

// Run against Vite. All API requests, including generation, stay inside the browser fixture.
async function openGuide(t, handleRequest, handleConnection, onSubmit = () => ({ status: 'QUEUED' })) {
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
  const jobs = []
  const reads = []
  await page.addInitScript(() => {
    window.streams = []
    window.EventSource = class extends EventTarget {
      constructor(url) {
        super()
        this.url = url
        window.streams.push(this)
      }
      close() { this.closed = true }
      send(type, data) {
        this.dispatchEvent(new MessageEvent(type, {
          data: JSON.stringify(data), lastEventId: String(data.event_id ?? data),
        }))
      }
    }
  })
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
    if (path === '/api/documents/42/generation-jobs') {
      const job = { job_id: randomUUID(), guid_id: guide.guid_id, guid_title: guide.title, created_at: guide.updated_at,
        event_id: jobs.length + 1, ...onSubmit() }
      jobs.unshift(job)
      return respond({ job_id: job.job_id }, 202)
    }
    if (path.startsWith('/api/generation-jobs')) {
      reads.push(path)
      if (path === '/api/generation-jobs') {
        return respond({ items: jobs, pageNumber: 1, totalPages: 1, totalElements: jobs.length, pageSize: 20 })
      }
      return respond({ ...examples.edit_conflict.body.response, job_id: path.split('/').pop() })
    }
    if (!opened) return respond(guide)
    return handleRequest({ request, respond, guide })
  })
  await mockAccount(page)
  await page.goto(CATCHUP_BROWSER_URL)
  await button('가이드 목록').click()
  await button(guide.title).click()
  await button('문단 1').click()
  opened = true
  const send = (type, data) => page.evaluate(([event, value]) => window.streams.at(-1).send(event, value), [type, data])
  return { page, button, jobs, reads, send, body: page.getByRole('textbox', { name: '본문', exact: true }) }
}

async function expectGenerationList(page) {
  await page.locator('.toast-stack').getByText('AI가 작업물을 생성하고 있어요.', { exact: true }).waitFor()
  await page.getByRole('heading', { name: '가이드 목록', exact: true }).waitFor()
}

const options = { timeout: 20000, skip: configured ? false : 'Configure the frontend, Playwright and Chromium' }

test('selected generation returns to guides and reconciles a missed result once', options, async t => {
  const { page, button, reads, jobs, send } = await openGuide(t, ({ respond, guide }) => respond(guide))
  await button('선택 생성').click()
  await expectGenerationList(page)
  Object.assign(jobs[0], { status: 'SUCCEEDED', application_status: 'APPLIED', event_id: 3 })
  await send('ready', 3)
  await page.locator('.toast-stack').getByText(/테스트 가이드 · 생성 완료/).waitFor()
  await send('job', jobs[0])
  assert.equal(await page.locator('.toast-stack').getByText(/생성 완료/).count(), 1)
  assert.deepEqual(reads, ['/api/generation-jobs'])
})

test('live list distinguishes draft conflicts from completion and only loads a draft on request', options, async t => {
  const { page, button, jobs, send, reads } = await openGuide(t, ({ respond, guide }) => respond(guide))
  await button('전체 생성').click()
  await expectGenerationList(page)
  await send('ready', 1)
  await button('알림 닫기').click()
  await button('AI 생성 작업').click()
  const table = page.getByRole('table', { name: 'AI 생성 작업 목록' })
  await table.getByText('대기', { exact: true }).waitFor()
  await send('job', { ...jobs[0], status: 'RUNNING', event_id: 2 })
  await table.getByText('생성 중', { exact: true }).waitFor()
  await send('job', { ...jobs[0], status: 'SUCCEEDED', event_id: 3, application_status: 'EDIT_CONFLICT' })
  await table.getByText('편집 충돌', { exact: true }).waitFor()
  await page.locator('.toast-stack').getByText(/편집 충돌/).waitFor()
  assert.ok(reads.every(path => path === '/api/generation-jobs'))
  await button('초안 보기').click()
  await page.getByRole('list', { name: '생성 초안' }).waitFor()
  await button('닫기').click()
  await send('job', { ...jobs[0], job_id: randomUUID(), status: 'FAILED', event_id: 4,
    failure_reason: 'USAGE_LIMIT_REACHED', guid_id: null })
  await table.getByText(/ChatGPT 사용 한도/).waitFor()
  await table.getByText('삭제됨').waitFor()
  await table.getByRole('button', { name: '테스트 가이드' }).click()
  await button('문단 1').waitFor()
  assert.equal(await page.evaluate(() => window.streams.some(stream => !stream.closed)), false)
  await button('← 가이드 상세 닫기').click()
  assert.equal(await page.evaluate(() => window.streams.at(-1).url), '/api/generation-jobs/events?after=4')
})

test('AI settings preserve manual edits and refresh generation access on return', options, async t => {
  let connected = false
  const writes = []
  const { page, button, body } = await openGuide(t, ({ request, respond, guide }) => {
    writes.push(request.method())
    if (request.method() === 'GET') return respond({ ...guide, bodies: [{ page_number: 1, paragraph_id: 9, content: '직접 작성' }] })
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
  await page.locator('.toast-stack').getByText('저장했어요.', { exact: true }).waitFor()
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
  assert.deepEqual(writes, ['PATCH', 'GET'])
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
      return limited ? { status: 'FAILED', failure_reason: 'USAGE_LIMIT_REACHED' }
        : { status: 'SUCCEEDED', application_status: 'APPLIED' }
    })
  await button('전체 생성').click()
  await expectGenerationList(page)
  await button('테스트 가이드').click()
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
  await expectGenerationList(page)
  await button('테스트 가이드').click()
  await page.waitForSelector('button[value="ALL"]:enabled')
  assert.ok(await button('전체 생성').isEnabled())
  assert.equal(await page.getByText(/최근 생성 요청에서 ChatGPT 사용 한도/).count(), 0)
  assert.equal(attempts, 2)
})

test('a rejected generation request keeps the guide open without a progress toast', options, async t => {
  const { page, button } = await openGuide(t, ({ respond, guide }) => respond(guide))
  await page.route('**/api/documents/42/generation-jobs', route => route.fulfill({
    status: 409, json: { error: 'GENERATION_JOB_DUPLICATE' },
  }))
  await button('전체 생성').click()
  await page.getByText(/같은 대상의 생성 요청/).waitFor()
  assert.ok(await button('전체 생성').isEnabled())
  assert.equal(await page.locator('.toast-stack').getByText('AI가 작업물을 생성하고 있어요.').count(), 0)
})

const { mockAccount } = require('./account.cjs')
const assert = require('node:assert/strict')
const { randomUUID } = require('node:crypto')
const { test } = require('node:test')

const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM } = process.env
const configured = CATCHUP_BROWSER_URL && CATCHUP_PLAYWRIGHT_MODULE && CATCHUP_CHROMIUM

test('AI settings resume the countdown and allow immediate retry after cancellation', {
  skip: configured ? false : 'Configure the frontend, Playwright and Chromium',
  timeout: 20000,
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  t.after(() => browser.close())
  const page = await browser.newPage()
  page.setDefaultTimeout(5000)
  const button = name => page.getByRole('button', { name, exact: true })
  const connection = '/api/ai/connection'
  const ready = { connectionStatus: 'READY', operationStatus: 'IDLE', generationAvailable: true }
  let current = ready
  const cancellations = []
  await page.route('**/api/**', async route => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    const reply = (response, status = 200) => route.fulfill({ status, json: { error: null, response } })
    if (path === '/api/sources') return reply({ items: [], pageNumber: 1, totalPages: 0 })
    if (path === connection && request.method() === 'GET') return reply(current)
    if (path === connection + '/reauthentication' && request.method() === 'POST') {
      current = { ...ready, operationStatus: 'SIGNING_IN', signInId: randomUUID(), signInExpiresAt: Date.now() + 60000 }
      return reply(current, 202)
    }
    if (path === connection + '/sign-ins/' + current.signInId && request.method() === 'DELETE') {
      cancellations.push(current.signInId)
      current = { ...ready, operationStatus: 'CANCELED' }
      return reply(current)
    }
    return route.abort()
  })
  await mockAccount(page)
  await page.goto(CATCHUP_BROWSER_URL)
  await button('AI 설정').click()
  await button('재인증').click()
  const timer = page.getByRole('timer')
  const initialTime = await timer.innerText()
  await page.waitForFunction(text => document.querySelector('[role="timer"]')?.innerText !== text, initialTime)
  const firstAttempt = current.signInId
  await button('자료보관').click()
  await button('AI 설정').click()
  await timer.waitFor()
  assert.ok(await button('연결 해제').isDisabled())
  await button('인증 취소').click()
  await page.getByText('ChatGPT 연결 요청이 취소됐어요.').waitFor()
  assert.deepEqual(cancellations, [firstAttempt])
  assert.equal(await timer.count(), 0)
  assert.ok(await button('연결 해제').isEnabled())
  await button('재인증').click()
  await button('인증 취소').waitFor()
  assert.notEqual(current.signInId, firstAttempt)
})

test('manual refresh shows progress, confirms unchanged status and allows retry after failure', {
  skip: configured ? false : 'Configure the frontend, Playwright and Chromium',
  timeout: 20000,
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  t.after(() => browser.close())
  const page = await browser.newPage()
  page.setDefaultTimeout(5000)
  const button = name => page.getByRole('button', { name, exact: true })
  const success = page.getByText('연결 상태를 새로고침했어요.')
  const release = Promise.withResolvers()
  let reads = 0
  await page.route('**/api/**', async route => {
    const request = route.request()
    if (new URL(request.url()).pathname === '/api/sources') {
      return route.fulfill({ json: { error: null, response: { items: [], pageNumber: 1, totalPages: 0 } } })
    }
    if (!request.url().endsWith('/api/ai/connection') || request.method() !== 'GET') return route.abort()
    reads += 1
    if (reads === 2) await release.promise
    if (reads === 3) return route.fulfill({ status: 503 })
    return route.fulfill({ json: { error: null, response: {
      connectionStatus: 'READY', operationStatus: 'IDLE', generationAvailable: true,
    } } })
  })
  await mockAccount(page)
  await page.goto(CATCHUP_BROWSER_URL)
  await button('AI 설정').click()
  const refresh = button('상태 새로고침')
  await refresh.waitFor()
  assert.equal(await success.count(), 0)
  const borders = await page.locator('.ai-connection-actions button').evaluateAll(buttons =>
    buttons.map(button => getComputedStyle(button).border))
  assert.equal(borders.length, 4)
  assert.equal(new Set(borders).size, 1)
  await refresh.click()
  assert.ok(await button('새로고침 중…').isDisabled())
  release.resolve()
  await success.waitFor()
  await refresh.click()
  await page.getByText('ChatGPT 연결 상태를 확인하지 못했어요.').waitFor()
  assert.equal(await success.count(), 0)
  await refresh.click()
  await success.waitFor()
  assert.equal(reads, 4)
})

test('reset is separate from disconnect and requires confirmation even after revocation', {
  skip: configured ? false : 'Configure the frontend, Playwright and Chromium',
  timeout: 20000,
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  t.after(() => browser.close())
  const page = await browser.newPage()
  page.setDefaultTimeout(5000)
  const button = name => page.getByRole('button', { name, exact: true })
  const connection = '/api/ai/connection'
  let state = 'READY'
  const mutations = []
  await page.route('**/api/**', async route => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    const reply = response => route.fulfill({ json: { error: null, response } })
    if (path === '/api/sources') return reply({ items: [], pageNumber: 1, totalPages: 0 })
    if (request.method() !== 'GET') {
      mutations.push([request.method(), path, request.headers()['x-catchup-request']])
      if (mutations.length === 2) {
        return route.fulfill({ status: 409, json: { error: 'AI_CONNECTION_BUSY', response: null } })
      }
      state = path === connection ? 'REVOKED' : 'NOT_REGISTERED'
    }
    return reply({ connectionStatus: state, operationStatus: 'IDLE', generationAvailable: state === 'READY' })
  })
  await mockAccount(page)
  await page.goto(CATCHUP_BROWSER_URL)
  await button('AI 설정').click()
  await button('연결 정보 초기화').click()
  const dialog = page.getByRole('dialog')
  await dialog.getByText(/인증 토큰과 Client ID/).waitFor()
  await button('취소').click()
  assert.equal(await dialog.isVisible(), false)
  assert.deepEqual(mutations, [])
  await button('연결 해제').click()
  await button('ChatGPT로 계속하기').waitFor()
  await button('연결 정보 초기화').click()
  await button('초기화').click()
  await page.getByText(/연결 정보 초기화를 확인하지 못했어요/).waitFor()
  assert.equal(await page.getByText(/연결 정보를 초기화했어요/).count(), 0)
  await button('상태 새로고침').click()
  await button('연결 정보 초기화').click()
  await button('초기화').click()
  await page.getByText(/연결 정보를 초기화했어요/).waitFor()
  assert.ok(await button('ChatGPT로 계속하기').isEnabled())
  assert.equal(await button('연결 정보 초기화').count(), 0)
  assert.deepEqual(mutations, [
    ['DELETE', connection, '1'],
    ['DELETE', connection + '/registration', '1'],
    ['DELETE', connection + '/registration', '1'],
  ])
})

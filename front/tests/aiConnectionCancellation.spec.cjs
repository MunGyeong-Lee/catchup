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

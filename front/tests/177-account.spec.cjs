const { browserUrl, requireDisposableApp, launchMockBrowser, mockBrowserUrl } = require('./browserGuard.cjs')
const assert = require('node:assert/strict')
const { randomUUID } = require('node:crypto')
const { join } = require('node:path')
const { test } = require('node:test')
const { testApi, testCredentials } = require('./account.cjs')

const { CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM, CATCHUP_EXPORT_ARTIFACTS } = process.env
const configured = browserUrl && CATCHUP_PLAYWRIGHT_MODULE && CATCHUP_CHROMIUM

async function browserPage(t, launch = requireDisposableApp) {
  const browser = await launch()
  t.after(() => browser.close())
  const context = await browser.newContext()
  const page = await context.newPage()
  page.setDefaultTimeout(8000)
  return page
}

const button = (page, name) => page.getByRole('button', { name, exact: true })

async function submit(page, account, action = '로그인') {
  await page.getByLabel('이메일', { exact: true }).fill(account.email)
  await page.getByLabel('비밀번호', { exact: true }).fill(account.password)
  await button(page, action).click()
}

async function register(page, account) {
  await button(page, '회원가입').click()
  await submit(page, account, '회원가입')
  await page.getByText(/가입이 완료됐어요/).waitFor()
  assert.equal(await page.getByLabel('비밀번호').inputValue(), '')
  assert.equal((await testApi(page).get('/api/auth/me')).status(), 401)
}

// Isolated Spring/PostgreSQL server only. Both users and every request are synthetic.
test('signup, login, two account boundaries, tab reset, server logout and session expiry', {
  skip: !(configured && process.env.CATCHUP_ACCOUNT_E2E === '1'), timeout: 100000,
}, async t => {
  const page = await browserPage(t)
  const owner = testCredentials()
  const other = testCredentials()
  const api = testApi(page)
  const errors = []
  const missingHeader = []
  page.on('pageerror', error => errors.push(error.message))
  page.on('request', request => {
    if (new URL(request.url()).pathname.startsWith('/api/') && ['POST', 'DELETE', 'PUT', 'PATCH'].includes(request.method())
        && request.headers()['x-catchup-request'] !== '1') missingHeader.push(new URL(request.url()).pathname)
  })
  await page.goto('/')
  await button(page, '로그인').waitFor()
  assert.equal(await button(page, '내 문서').count(), 0)
  if (CATCHUP_EXPORT_ARTIFACTS) await page.screenshot({ path: join(CATCHUP_EXPORT_ARTIFACTS, 'account-login.png') })
  await submit(page, { email: owner.email, password: ' '.repeat(12) })
  await page.getByText(/공백만 사용할 수 없고/).waitFor()
  await register(page, owner)
  await button(page, '회원가입').click()
  await submit(page, owner, '회원가입')
  await page.getByText(/이미 가입한 이메일/).waitFor()
  await button(page, '로그인으로 돌아가기').click()
  await submit(page, { ...owner, password: randomUUID() })
  await page.getByText(/비밀번호가 올바르지 않아요/).waitFor()
  await submit(page, owner)
  await button(page, '로그아웃').waitFor()
  assert.ok((await page.context().cookies()).some(cookie => cookie.httpOnly))
  assert.equal(await page.evaluate(() => document.cookie), '')
  await page.reload()
  await page.getByText(owner.email, { exact: true }).filter({ visible: true }).waitFor()
  const title = '계정 분리 ' + randomUUID().slice(0, 8)
  async function create(path, data) {
    const response = await api.post(path, { data })
    assert.equal(response.status(), 201, path + ' ' + await response.text())
    return (await response.json()).response
  }
  const source = await create('/api/sources', { source_type: 'WRITING_STYLE', name: title, content: '요약형' })
  const template = await create('/api/templates', {
    title, document_type: 'COVER_LETTER', structure: { pages: [{ heading_id: 1, paragraph_ids: [1] }] },
  })
  const guide = await create('/api/documents', {
    title, guid_type: 'COVER_LETTER', template_id: template.template_id,
    pages: [{ page_number: 1, question: '경력', paragraphs: [{ paragraph_id: 1, guidelines: '역할 설명' }] }],
  })
  const sourcePath = '/api/sources/' + source.sourceId
  const templatePath = '/api/templates/' + template.template_id
  const guidePath = '/api/documents/' + guide.guid_id
  await button(page, '내 문서').click()
  await button(page, title).click()
  await button(page, '문단 1').click()
  await page.getByRole('textbox', { name: '본문', exact: true }).fill('첫 계정에만 저장한 본문')
  await button(page, '가이드 저장').click()
  await page.getByText('저장했어요.').waitFor()
  const tab = await page.context().newPage()
  await tab.goto('/')
  await button(tab, 'AI 생성 작업').click()
  await tab.locator('.generation-live[data-connected=true]').waitFor()
  await button(page, '로그아웃').click()
  await button(tab, '로그인').waitFor()
  await page.getByText('로그아웃했어요.').waitFor()
  assert.equal((await testApi(page).get(guidePath)).status(), 401)
  await register(page, other)
  await submit(page, other)
  await page.getByText(other.email, { exact: true }).filter({ visible: true }).waitFor()
  await tab.getByText(other.email, { exact: true }).filter({ visible: true }).waitFor()
  await tab.close()
  assert.equal(await page.getByText(owner.email).count(), 0)
  const ai = await testApi(page).get('/api/ai/connection')
  assert.equal(ai.status(), 200)
  assert.equal((await ai.json()).response.generationAvailable, false)
  for (const path of ['/api/sources', '/api/templates', '/api/documents', '/api/generation-jobs']) {
    const listing = await testApi(page).get(path + '?page_number=1&page_size=10')
    assert.equal(listing.status(), 200, path)
    assert.deepEqual((await listing.json()).response.items, [], path)
  }
  await button(page, '내 문서').click()
  await page.getByText('등록된 문서가 없어요.').waitFor()
  await button(page, '템플릿').click()
  await page.getByText('등록된 템플릿이 없어요.').waitFor()
  for (const path of [guidePath, templatePath, sourcePath, guidePath + '/download?format=PDF']) {
    assert.equal((await testApi(page).get(path)).status(), 404, path)
  }
  for (const path of [guidePath, templatePath, sourcePath]) assert.equal((await api.delete(path)).status(), 404, path)
  assert.equal((await api.put(sourcePath, { data: { source_type: 'WRITING_STYLE', name: title, content: '타인 변경', attachment_ids: [] } })).status(), 404)
  assert.equal((await api.post(guidePath + '/export', { data: { format: 'PDF' } })).status(), 404)
  assert.equal((await api.post(guidePath + '/generation-jobs', { data: { scope: 'ALL' } })).status(), 404)
  await button(page, '로그아웃').click()
  await submit(page, owner)
  await button(page, title).waitFor()
  assert.equal((await (await testApi(page).get(sourcePath)).json()).response.content, '요약형')
  assert.equal((await (await testApi(page).get(guidePath)).json()).response.bodies[0].content, '첫 계정에만 저장한 본문')
  if (CATCHUP_EXPORT_ARTIFACTS) await page.screenshot({ path: join(CATCHUP_EXPORT_ARTIFACTS, 'account-library.png') })
  const pdf = await api.post(guidePath + '/export', { data: { format: 'PDF' } })
  assert.equal(pdf.status(), 200, pdf.ok() ? undefined : await pdf.text())
  assert.equal((await pdf.body()).subarray(0, 4).toString(), '%PDF')
  for (const path of [guidePath, templatePath, sourcePath]) assert.equal((await api.delete(path)).status(), 200, path)
  await page.context().clearCookies()
  await button(page, '템플릿').click()
  await page.getByText(/로그인 시간이 만료됐어요/).waitFor()
  assert.equal(await button(page, '로그아웃').count(), 0)
  assert.deepEqual(missingHeader, [])
  assert.deepEqual(errors, [])
})

test('idle session expiry unmounts the workspace and closes the generation stream', {
  skip: !mockBrowserUrl, timeout: 25000,
}, async t => {
  const page = await browserPage(t, launchMockBrowser)
  await page.addInitScript(() => {
    window.streams = []
    window.EventSource = class extends EventTarget {
      constructor() { super(); window.streams.push(this) }
      close() { this.closed = true }
    }
  })
  await page.route('**/api/**', route => {
    const response = route.request().url().endsWith('/api/auth/me')
      ? { user_id: 1, email: 'test@example.test', expires_at: new Date(Date.now() + 1800).toISOString() }
      : { items: [], pageNumber: 1, totalPages: 0 }
    return route.fulfill({ json: { error: null, response } })
  })
  await page.goto('/')
  await button(page, '로그아웃').waitFor()
  await page.getByText(/로그인 시간이 만료됐어요/).waitFor()
  assert.ok(await page.evaluate(() => window.streams.length > 0 && window.streams.every(stream => stream.closed)))
})

test('SSE authentication failure rechecks the session and clears the previous user on a narrow screen', {
  skip: !mockBrowserUrl, timeout: 25000,
}, async t => {
  const page = await browserPage(t, launchMockBrowser)
  await page.setViewportSize({ width: 360, height: 800 })
  let sessionActive = true
  const account = testCredentials()
  await page.addInitScript(() => {
    window.EventSource = class extends EventTarget {
      static CLOSED = 2
      constructor() { super(); window.stream = this }
      close() { this.readyState = 2 }
    }
  })
  await page.route('**/api/**', route => {
    if (route.request().url().endsWith('/api/auth/me')) {
      return sessionActive ? route.fulfill({
        json: { error: null, response: { user_id: 1, email: account.email, expires_at: new Date(Date.now() + 3600000).toISOString() } },
      }) : route.fulfill({ status: 401, json: { error: 'UNAUTHENTICATED' } })
    }
    return route.fulfill({ json: { error: null, response: { items: [], pageNumber: 1, totalPages: 0 } } })
  })
  await page.goto('/')
  await button(page, '로그아웃').waitFor()
  assert.ok(await page.evaluate(() => document.body.scrollWidth <= window.innerWidth))
  await button(page, 'AI 생성 작업').click()
  await page.getByText('접수된 생성 작업이 없어요.').waitFor()
  sessionActive = false
  await page.evaluate(() => { window.stream.close(); window.stream.onerror() })
  await page.getByText(/로그인 시간이 만료됐어요/).waitFor()
  assert.equal(await page.getByText(account.email).count(), 0)
  assert.ok(await page.evaluate(() => document.body.scrollWidth <= window.innerWidth))
})

test('floating labels, password controls and remembering only a successful login email', {
  skip: !(configured && process.env.CATCHUP_ACCOUNT_E2E === '1'), timeout: 30000,
}, async t => {
  const page = await browserPage(t)
  const account = testCredentials()
  await page.setViewportSize({ width: 360, height: 760 })
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await page.goto('/')
  await button(page, '회원가입').click()
  await page.getByLabel('이름 또는 닉네임 (선택)').fill('  테스트 이름  ')
  await submit(page, account, '회원가입')
  await page.getByText(/가입이 완료됐어요/).waitFor()
  const email = page.getByLabel('이메일', { exact: true })
  const password = page.getByLabel('비밀번호', { exact: true })
  const remember = page.getByRole('checkbox', { name: '아이디 기억하기' })
  const saved = () => page.evaluate(() => localStorage.getItem('catchup.rememberedEmail'))
  await button(page, '이메일 지우기').click()
  assert.ok(await email.evaluate(input => input === document.activeElement))
  const label = page.locator('label[for="account-email"]')
  const floated = (await label.boundingBox()).y
  await password.click()
  assert.ok((await label.boundingBox()).y > floated)
  await email.fill(account.email)
  await password.fill('wrong-password')
  assert.equal((await label.boundingBox()).y, floated)
  await button(page, '비밀번호 표시').click()
  assert.equal(await password.getAttribute('type'), 'text')
  await button(page, '비밀번호 지우기').click()
  assert.equal(await password.getAttribute('type'), 'password')
  assert.equal(await password.inputValue(), '')
  await remember.check()
  await submit(page, { ...account, password: 'wrong-password' })
  await page.getByText(/비밀번호가 올바르지 않아요/).waitFor()
  assert.equal(await saved(), null)
  await submit(page, account)
  await page.setViewportSize({ width: 1100, height: 760 })
  await page.getByRole('navigation', { name: '소스 카테고리' }).getByText('테스트 이름', { exact: true }).waitFor()
  await page.reload()
  await page.getByRole('navigation', { name: '소스 카테고리' }).getByText('테스트 이름', { exact: true }).waitFor()
  await button(page, '로그아웃').click()
  await page.setViewportSize({ width: 360, height: 760 })
  await remember.waitFor()
  assert.equal(await saved(), account.email)
  assert.ok(await page.evaluate(value => !JSON.stringify(localStorage).includes(value), account.password))
  await page.reload()
  assert.equal(await email.inputValue(), account.email)
  assert.equal(await password.inputValue(), '')
  assert.ok(await remember.isChecked())
  await remember.uncheck()
  assert.equal(await saved(), null)
  await page.reload()
  assert.equal(await email.inputValue(), '')
  assert.ok(await page.evaluate(() => document.body.scrollWidth <= innerWidth))
})

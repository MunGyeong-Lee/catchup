const assert = require('node:assert/strict')
const { randomUUID } = require('node:crypto')
const { test } = require('node:test')
const { browserUrl, requireDisposableApp } = require('./browserGuard.cjs')
const { testApi, loginFixture } = require('./account.cjs')

test('isolated UI and fixtures share only their own cookie and check anonymous POST and multipart responses', {
  skip: !browserUrl, timeout: 150000,
}, async t => {
  const browser = await requireDisposableApp()
  t.after(() => browser.close())
  const page = await browser.newPage()
  const api = testApi(page)
  assert.equal((await api.get('/api/auth/me')).status(), 401)
  await loginFixture(page)
  assert.equal((await api.get('/api/auth/me')).status(), 200)
  const sibling = await browser.newPage()
  assert.equal((await testApi(sibling).get('/api/auth/me')).status(), 401)
  await page.goto('/')
  await page.getByRole('button', { name: '로그아웃', exact: true }).waitFor({ timeout: 8000 })
  assert.equal(await page.evaluate(() => document.cookie), '')
  const context = page.context()
  const questionId = randomUUID()
  const chat = client => client.post('/api/documents/chat', { data: {
    sessionId: randomUUID(), requestId: randomUUID(), documentType: 'COVER_LETTER',
    content: { schemaVersion: 1, questions: [{ questionId, question: '경력', answer: '', maxLength: 500 }] },
    context: {}, history: [], message: '답변 작성', selection: { questionId },
  } })
  assert.equal((await chat(testApi(sibling))).status(), 401)
  const tab = await context.newPage()
  await tab.goto('/')
  await tab.getByRole('button', { name: '로그아웃', exact: true }).waitFor()
  assert.equal((await testApi(tab).get('/api/auth/me')).status(), 200)
  const assertChat = async client => {
    const result = await chat(client)
    assert.equal(result.status(), 200)
    assert.match(result.headers()['content-type'], /^text\/event-stream/)
    assert.match(await result.text(), /event:\s*started.*검증한 답변.*event:\s*completed/s)
  }
  await assertChat(testApi(tab))
  await tab.close()
  await page.reload()
  await page.getByRole('button', { name: '로그아웃', exact: true }).waitFor()
  // Reject an invalid source before any storage access. The source part must be parsed for validation.
  const multipart = new FormData()
  multipart.append('source', new Blob([JSON.stringify({
    source_type: 'TARGET_COMPANY', name: '', company_name: 'Fixture', job_title: 'Fixture',
  })], { type: 'application/json' }), 'source.json')
  multipart.append('requestId', randomUUID())
  multipart.append('files', new Blob(['%PDF-1.7'], { type: 'application/pdf' }), 'fixture.pdf')
  const invalid = await api.post('/api/sources', { multipart })
  assert.equal(invalid.status(), 400)
  assert.equal((await invalid.json()).error, 'VALIDATION_FAILED')
  await page.getByRole('button', { name: '로그아웃', exact: true }).click()
  await page.getByRole('button', { name: '로그인', exact: true }).waitFor({ timeout: 8000 })
  assert.equal((await api.get('/api/auth/me')).status(), 401)
  assert.equal((await chat(api)).status(), 401)
  await loginFixture(page)
  await page.reload()
  await page.getByRole('button', { name: '로그아웃', exact: true }).waitFor()
  assert.equal((await api.get('/api/auth/me')).status(), 200)
  await assertChat(api)
  assert.equal((await testApi(sibling).get('/api/auth/me')).status(), 401)
})

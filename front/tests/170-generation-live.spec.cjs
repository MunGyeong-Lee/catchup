const { loginFixture, testApi } = require('./account.cjs')
const assert = require('node:assert/strict')
const { randomUUID } = require('node:crypto')
const { join } = require('node:path')
const { test } = require('node:test')
const { CATCHUP_BROWSER_URL, CATCHUP_CHROMIUM, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_EXPORT_ARTIFACTS } = process.env

// The isolated backend must have a connected plan. No HTTP requests or SSE frames are intercepted.
test('delivers a cover letter result once after leaving the editor, including when already completed', {
  timeout: 420000, skip: process.env.CATCHUP_ACTIVITY_LIVE !== '1',
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  const context = await browser.newContext({ baseURL: CATCHUP_BROWSER_URL, viewport: { width: 1360, height: 960 } })
  const page = await context.newPage()
  await loginFixture(page, { connected: true })
  page.setDefaultTimeout(12000)
  const button = name => page.getByRole('button', { name, exact: true })
  const title = '생성 상태 검증 ' + randomUUID().slice(0, 8)
  const requests = []
  const paths = []
  let templatePath
  async function request(method, path, data) {
    const response = await testApi(page).fetch(path, { method, data })
    const result = await response.json()
    assert.ok(response.ok(), JSON.stringify(result))
    return result.response
  }
  t.after(async () => {
    try {
      for (const path of paths) await testApi(page).delete(path)
      if (templatePath) await testApi(page).delete(templatePath)
    } finally {
      await browser.close()
    }
  })
  const template = await request('POST', '/api/templates', { document_type: 'COVER_LETTER', title,
    structure: { pages: [{ heading_id: 1, paragraph_ids: [1, 2] }] } })
  templatePath = '/api/templates/' + template.template_id
  const titles = [title + ' A', title + ' B']
  for (const name of titles) {
    const guide = await request('POST', '/api/documents', { title: name, template_id: template.template_id,
      guid_type: 'COVER_LETTER', pages: [{ page_number: 1, question: '병목을 해결한 사례는 무엇인가요?',
        materials: { direct_input: '나래 주문 API에서 중복 조회를 제거해 응답 시간을 820ms에서 230ms로 줄였습니다.' },
        paragraphs: [{ paragraph_id: 1, guidelines: '문제와 원인만 한 문장으로 작성합니다.' },
          { paragraph_id: 2, guidelines: '해결 과정과 수치 결과를 한 문장으로 연결합니다.' }] }] })
    paths.push('/api/documents/' + guide.guid_id)
  }
  await page.addInitScript(() => {
    window.streams = []
    window.notices = []
    const original = window.EventSource
    window.EventSource = class extends original {
      constructor(...args) {
        super(...args)
        window.streams.push(this)
      }
    }
    new MutationObserver(records => {
      for (const record of records) {
        if (record.target.matches?.('.toast-stack')) {
          for (const node of record.addedNodes) window.notices.push(node.textContent)
        }
      }
    }).observe(document, { subtree: true, childList: true })
  })
  page.on('request', req => {
    if (req.method() === 'GET' && new URL(req.url()).pathname.startsWith('/api/generation-jobs')) requests.push(req.url())
  })
  await page.goto('/')
  await page.waitForFunction(() => window.streams.some(stream => stream.readyState === 1))
  const jobs = []
  for (const [index, name] of titles.entries()) {
    await button('가이드 목록').click()
    await button(name).click()
    await button('전체 생성').waitFor()
    await page.waitForFunction(() => window.streams.every(stream => stream.readyState === 2))
    requests.length = 0
    const [accepted] = await Promise.all([
      page.waitForResponse(response => response.url().endsWith(paths[index] + '/generation-jobs')),
      button('전체 생성').click(),
    ])
    assert.equal(accepted.status(), 202, await accepted.text())
    const jobId = (await accepted.json()).response.job_id
    jobs.push(jobId)
    await page.getByText('AI가 작업물을 생성하고 있어요.').waitFor()
    await page.getByRole('heading', { name: '가이드 목록', exact: true }).waitFor()
    if (!index) {
      const deletion = await testApi(page).delete(paths[index])
      assert.equal(deletion.status(), 409)
      assert.equal((await deletion.json()).error, 'GUID_GENERATION_ACTIVE')
    } else {
      // An independent test observer learns when the job has finished without polling the detail page.
      const observer = await context.newPage()
      await observer.goto('/')
      await observer.getByRole('button', { name: 'AI 생성 작업', exact: true }).click()
      await observer.locator(`tr[data-job-id="${jobId}"]`).getByText('완료', { exact: true }).waitFor({ timeout: 150000 })
      await observer.close()
    }
    assert.ok(requests.filter(url => url.endsWith('/' + jobId)).length <= 1)
    await button('AI 생성 작업').click()
    const row = page.locator(`tr[data-job-id="${jobId}"]`)
    await row.getByText('완료', { exact: true }).waitFor({ timeout: 150000 })
    assert.ok((await row.innerText()).includes(name))
    await page.waitForFunction(name => window.notices.some(text => text.includes(name) && text.includes('생성 완료')), name)
    const saved = await request('GET', paths[index])
    assert.equal(saved.bodies.length, 2)
    t.diagnostic(name + ' ' + jobId + ' ' + saved.bodies.map(body => body.content).join(' '))
    assert.equal(requests.filter(url => url.endsWith('/' + jobId)).length <= 1, true)
  }
  if (CATCHUP_EXPORT_ARTIFACTS) await page.screenshot({ path: join(CATCHUP_EXPORT_ARTIFACTS, 'activity.png') })
  await button('가이드 목록').click()
  await button(titles[0]).click()
  await page.getByRole('button', { name: /가이드 상세 닫기/ }).click()
  await button('AI 생성 작업').click()
  await page.locator(`tr[data-job-id="${jobs[1]}"]`).waitFor()
  const notices = await page.evaluate(() => window.notices)
  for (const name of titles) assert.equal(notices.filter(text => text.includes(name) && text.includes('생성 완료')).length, 1)
  for (const path of paths) await request('DELETE', path)
  paths.length = 0
  const list = await request('GET', '/api/generation-jobs?page_number=1&page_size=20')
  for (const [index, jobId] of jobs.entries()) {
    const item = list.items.find(entry => entry.job_id === jobId)
    assert.equal(item.guid_id, null)
    assert.equal(item.guid_title, titles[index])
    assert.ok(!('input_snapshot' in item || 'draft_contents' in item))
  }
})

import { loginFixture, testApi } from './account.cjs'
import assert from 'node:assert/strict'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { deleteGuide } from '../src/careerRequests.js'

test('deletes the specified guide and requires the empty success envelope', async t => {
  const fetch = t.mock.method(globalThis, 'fetch', async () => Response.json({ error: null, response: null }))
  await deleteGuide(12)
  assert.deepEqual(fetch.mock.calls[0].arguments, ['/api/documents/12', { method: 'DELETE', headers: { 'X-Catchup-Request': '1' } }])
  fetch.mock.mockImplementation(async () => Response.json({ error: null, response: {} }))
  await assert.rejects(deleteGuide(12), /삭제하지 못했어요/)
  fetch.mock.mockImplementation(async () => Response.json({ error: 'GUID_NOT_FOUND', error_message: '대상 없음' },
    { status: 404 }))
  await assert.rejects(deleteGuide(12), /대상 없음/)
})

const { CATCHUP_BROWSER_URL: browserUrl, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM } = process.env

test('cancels list deletion and retries editor deletion without losing input', {
  skip: !(browserUrl && CATCHUP_PLAYWRIGHT_MODULE && CATCHUP_CHROMIUM) && 'Requires a disposable Catchup database and Chromium',
}, async () => {
  const { chromium } = createRequire(import.meta.url)(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  try {
    const page = await browser.newPage({ baseURL: browserUrl })
    await loginFixture(page)
    page.setDefaultTimeout(10000)
    const create = async (path, data) => {
      const response = await testApi(page).post(path, { data })
      assert.equal(response.status(), 201, await response.text())
      return (await response.json()).response
    }
    const { template_id } = await create('/api/templates', {
      document_type: 'COVER_LETTER', title: '삭제 검증용 템플릿',
      structure: { pages: [{ heading_id: 1, paragraph_ids: [1] }] },
    })
    const createGuide = title => create('/api/documents', { template_id, guid_type: 'COVER_LETTER', title,
      pages: [{ page_number: 1, question: '질문', paragraphs: [{ paragraph_id: 1, guidelines: '지침' }] }] })
    const title = '삭제 검증 가이드 ' + template_id
    const { guid_id } = await createGuide(title)
    const keptTitle = '삭제 검증 보존 대상 ' + template_id
    const keptGuide = await createGuide(keptTitle)
    const path = '/api/documents/' + guid_id
    await page.goto('/')
    await page.getByRole('button', { name: '가이드 목록', exact: true }).click()
    const button = name => page.getByRole('button', { name, exact: true })
    const dialog = page.getByRole('dialog')
    let deletes = 0
    page.on('request', req => { if (req.method() === 'DELETE') deletes++ })
    await button(title + ' 삭제').click()
    assert.equal(await dialog.getByRole('heading').innerText(), '‘' + title + '’ 가이드를 삭제할까요?')
    await button('취소').click()
    await dialog.waitFor({ state: 'hidden' })
    assert.equal(deletes, 0)
    await button(title).click()
    const input = page.getByLabel('가이드 제목')
    await input.fill('미저장 제목')
    await button('가이드 삭제').click()
    assert.equal(await dialog.getByRole('heading').innerText(), '‘' + title + '’ 가이드를 삭제할까요?')
    await page.route('**' + path, route => route.abort(), { times: 1 })
    await dialog.getByRole('button', { name: '삭제', exact: true }).click()
    await dialog.getByRole('alert').waitFor()
    assert.equal(await input.inputValue(), '미저장 제목')
    assert.equal((await page.request.get(path)).status(), 200)
    const deleted = page.waitForResponse(response => new URL(response.url()).pathname === path
      && response.request().method() === 'DELETE')
    await dialog.getByRole('button', { name: '삭제', exact: true }).click()
    assert.equal((await deleted).status(), 200)
    await dialog.waitFor({ state: 'hidden' })
    await button(keptTitle).waitFor()
    await button(title).waitFor({ state: 'hidden' })
    assert.equal((await page.request.get(path)).status(), 404)
    const keptPath = '/api/documents/' + keptGuide.guid_id
    assert.equal((await page.request.get(keptPath)).status(), 200)

    await button(keptTitle + ' 삭제').click()
    assert.equal((await testApi(page).delete(keptPath)).status(), 200)
    const missing = page.waitForResponse(response => new URL(response.url()).pathname === keptPath
      && response.request().method() === 'DELETE')
    await dialog.getByRole('button', { name: '삭제', exact: true }).click()
    assert.equal((await missing).status(), 404)
    await dialog.getByRole('alert').waitFor()
    await button('취소').click()
    await button(keptTitle).waitFor()
  } finally {
    await browser.close()
  }
})

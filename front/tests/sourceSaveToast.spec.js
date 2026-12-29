import assert from 'node:assert/strict'
import test from 'node:test'
import { launchMockBrowser, mockBrowserUrl } from './browserGuard.cjs'
import { mockAccount } from './account.cjs'

test('source saves restart one success toast and failed edits preserve the draft', { skip: !mockBrowserUrl }, async t => {
  const browser = await launchMockBrowser()
  t.after(() => browser.close())
  const page = await browser.newPage()
  page.setDefaultTimeout(5000)
  await page.clock.install()
  let saved
  let rejectSave = true
  const writes = []
  await page.route(mockBrowserUrl + '/api/**', route => {
    const request = route.request()
    const { pathname } = new URL(request.url())
    const ok = (response, status = 200) => route.fulfill({ status, json: { error: null, response } })
    if (request.method() === 'GET') {
      if (pathname === '/api/sources/7') return ok(saved)
      const items = saved && pathname === '/api/sources' ? [saved] : []
      return ok({ items, pageNumber: 1, totalPages: 1, totalElements: items.length, pageSize: 9 })
    }
    writes.push([request.method(), pathname, request.postDataJSON()])
    if (rejectSave) return route.fulfill({ status: 503, json: { error: 'UNAVAILABLE', error_message: '검증용 저장 실패' } })
    const { name, content, source_type: sourceType } = request.postDataJSON()
    const createdAt = '2026-11-01T00:00:00Z'
    saved = { sourceId: 7, name, content, sourceType, attachments: [], createdAt, updatedAt: createdAt }
    return ok({ sourceId: 7 }, request.method() === 'POST' ? 201 : 200)
  })
  await mockAccount(page)
  await page.goto(mockBrowserUrl)
  const click = name => page.getByRole('button', { name, exact: true }).click()
  const toast = page.locator('.toast-bar[data-kind="success"]')
  const checkFailure = async (submit, input, value) => {
    await click(submit)
    await page.getByRole('alert').filter({ hasText: '검증용 저장 실패' }).waitFor()
    assert.equal(await toast.count(), 0)
    assert.equal(await input.inputValue(), value)
    await click('알림 닫기')
  }
  await click('소스 등록')
  await page.locator('#source-type').click()
  await page.getByRole('option', { name: '기타', exact: true }).click()
  await page.locator('#name').fill('활동 기록')
  await page.locator('#content').fill('처음 작성')
  await checkFailure('소스 등록', page.locator('#content'), '처음 작성')
  rejectSave = false
  await click('소스 등록')
  await page.getByText('처음 작성', { exact: true }).waitFor()
  assert.equal(await toast.getByRole('status').innerText(), '저장했어요.')
  await click('← 소스 목록')
  await click('활동 기록 수정')
  await page.locator('#edit-content').fill('수정한 내용')
  await page.clock.fastForward(3000)
  await click('수정 저장')
  await page.getByText('수정한 내용', { exact: true }).waitFor()
  const detail = page.locator('.career-detail-panel')
  const layout = await detail.boundingBox()
  await page.clock.fastForward(2500)
  assert.equal(await toast.count(), 1)
  assert.equal(await toast.getAttribute('data-leaving'), null)
  assert.equal(await toast.getByRole('status').innerText(), '저장했어요.')
  await page.clock.fastForward(2600)
  await toast.waitFor({ state: 'detached' })
  assert.deepEqual(await detail.boundingBox(), layout)
  await click('← 소스 목록')
  await click('활동 기록 수정')
  await page.locator('#edit-content').fill('저장 전 내용')
  rejectSave = true
  await checkFailure('수정 저장', page.locator('#edit-content'), '저장 전 내용')
  const create = { source_type: 'OTHER_TEXT', name: '활동 기록', content: '처음 작성' }
  const update = { ...create, content: '수정한 내용', attachment_ids: [] }
  assert.deepEqual(writes, [
    ['POST', '/api/sources', create], ['POST', '/api/sources', create],
    ['PUT', '/api/sources/7', update], ['PUT', '/api/sources/7', { ...update, content: '저장 전 내용' }],
  ])
})

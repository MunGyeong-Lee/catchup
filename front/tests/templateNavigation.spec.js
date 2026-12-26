import assert from 'node:assert/strict'
import test from 'node:test'
import { launchMockBrowser, mockBrowserUrl } from './browserGuard.cjs'
import { mockAccount } from './account.cjs'

test('template navigation protects only unsaved title and layout edits', { skip: !mockBrowserUrl }, async t => {
  const browser = await launchMockBrowser()
  t.after(() => browser.close())
  const page = await browser.newPage()
  page.setDefaultTimeout(5000)
  let saved
  let conflict = true
  await page.route(mockBrowserUrl + '/api/**', route => {
    const request = route.request()
    const { pathname } = new URL(request.url())
    const ok = response => route.fulfill({ json: { error: null, response } })
    if (pathname === '/api/templates/7' && request.method() === 'GET') return ok(saved)
    if (pathname === '/api/templates' && request.method() === 'GET') return ok({ items: saved ? [saved] : [], totalPages: 1 })
    if (pathname === '/api/templates' || pathname === '/api/templates/7') {
      if (conflict) return route.fulfill({ status: 409, json: { error: 'DOCUMENT_REVISION_CONFLICT' } })
      saved = { ...request.postDataJSON(), templateId: 7, revision: (saved?.revision ?? -1) + 1 }
      return ok(saved)
    }
    return ok({ items: [], pageNumber: 1, totalPages: 0 })
  })
  await mockAccount(page)
  await page.goto(mockBrowserUrl)
  const button = name => page.getByRole('button', { name, exact: true })
  const click = name => button(name).click()
  const title = page.getByLabel('템플릿 이름')
  const dialog = page.getByRole('dialog', { name: '작성한 내용을 아직 저장하지 않았어요.' })
  await click('템플릿')
  await click('새 템플릿')
  await title.fill('되돌릴 제목')
  await title.fill('')
  await click('페이지 추가')
  await click('실행취소')
  await click('목록')
  await click('새 템플릿')
  await title.fill('유지할 이름')
  for (const navigate of [() => click('목록'), () => click('내 문서'), () => page.goBack()]) {
    await navigate()
    await dialog.waitFor()
    await click('계속 작업')
    assert.equal(await title.inputValue(), '유지할 이름')
  }
  const warning = page.waitForEvent('dialog')
  await page.evaluate(() => setTimeout(() => location.reload(), 0))
  const nativeDialog = await warning
  assert.equal(nativeDialog.type(), 'beforeunload')
  await nativeDialog.dismiss()
  assert.equal(await title.inputValue(), '유지할 이름')
  await click('저장')
  await page.getByText(/다른 곳에서 변경됐습니다/).waitFor()
  await click('목록')
  await click('계속 작업')
  conflict = false
  await click('저장')
  await page.getByText('저장했습니다.').waitFor()
  await click('목록')
  await click('편집')
  await click('페이지 추가')
  await click('자료보관')
  await dialog.waitFor()
  await page.keyboard.press('Escape')
  assert.equal(await page.locator('select[aria-label="페이지"] option').count(), 2)
  await click('저장')
  await page.getByText('저장했습니다.').waitFor()
  assert.equal(saved.structure.pages.length, 2)
  await click('자료보관')
  await button('소스 등록').waitFor()
  await click('템플릿')
  await click('편집')
  await title.fill('버릴 이름')
  await click('목록')
  await click('나가기')
  await click('편집')
  assert.equal(await title.inputValue(), '유지할 이름')
  await title.fill('버릴 이름')
  await page.goBack()
  await click('나가기')
  await button('소스 등록').waitFor()
})

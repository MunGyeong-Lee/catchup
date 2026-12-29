import assert from 'node:assert/strict'
import test from 'node:test'
import { launchMockBrowser, mockBrowserUrl } from './browserGuard.cjs'
import { mockAccount } from './account.cjs'

for (const embedded of [false, true]) {
  const screen = embedded ? 'document popup' : 'source form'
  test(`${screen} saves only guide name and instructions and preserves failed edits`, {
    skip: !mockBrowserUrl,
  }, async t => {
    const browser = await launchMockBrowser()
    t.after(() => browser.close())
    const page = await browser.newPage({ viewport: { width: 1440, height: 900 } })
    page.setDefaultTimeout(5000)
    let saved
    let rejectSave
    const writes = []
    const unexpected = []
    page.on('dialog', dialog => {
      unexpected.push(dialog.message())
      return dialog.dismiss()
    })
    await page.route(mockBrowserUrl + '/api/**', route => {
      const request = route.request()
      const { pathname, searchParams } = new URL(request.url())
      const ok = (response, status = 200) => route.fulfill({ status, json: { error: null, response } })
      if (request.method() === 'GET') {
        if (pathname === '/api/sources/7') return ok(saved)
        if (searchParams.has('sourceType') || !['/api/sources', '/api/documents', '/api/templates'].includes(pathname)) {
          unexpected.push(request.url())
        }
        const items = pathname === '/api/sources' && saved ? [saved] : []
        return ok({ items, pageNumber: 1, totalPages: 1, pageSize: 9, totalElements: items.length })
      }
      const body = request.postDataJSON()
      writes.push([request.method(), pathname, body])
      if (rejectSave) return route.fulfill({ status: 400, json: { error_message: '가이드 저장 실패' } })
      saved = { sourceId: 7, sourceType: body.source_type, name: body.name, content: body.content, attachments: [] }
      return ok({ sourceId: 7 }, request.method() === 'POST' ? 201 : 200)
    })
    await mockAccount(page)
    await page.goto(mockBrowserUrl)
    const click = name => page.getByRole('button', { name, exact: true }).click()
    const openGuides = () => page.locator('.document-settings').getByRole('button', { name: /가이드/ }).click()
    if (embedded) {
      await click('내 문서')
      await click('새 문서 만들기')
      await openGuides()
    }
    await click('소스 등록')
    await page.locator('#source-type').click()
    await page.getByRole('option', { name: '작성 가이드' }).click()
    const toast = page.locator('.toast-bar[data-kind="success"]')
    for (const editing of [false, true]) {
      const prefix = editing ? 'edit-' : ''
      const name = editing ? '수정 지침' : '공유 지침'
      const content = editing ? '짧게 쓰기' : '쉽게 쓰기'
      const form = page.locator('form.ui-panel')
      const submit = form.getByRole('button', { name: editing ? '공유 원본 저장' : '소스 등록', exact: true })
      const fields = page.locator('.career-editor-fields')
      await fields.locator('#' + prefix + 'name').fill(name)
      const instructions = fields.locator('#' + prefix + 'content')
      await instructions.fill(content)
      assert.deepEqual(await fields.locator('input, textarea, select').evaluateAll(inputs => inputs.map(input => input.id)),
        [prefix + 'name', prefix + 'content'])
      assert.doesNotMatch(await form.innerText(), /지원회사|레퍼런스|적용 검토|참고 자료|공유 중인 모든 문서/)
      rejectSave = true
      await submit.click()
      const error = page.locator(embedded ? '.document-source-dialog' : '.toast-bar').getByRole('alert')
      await error.filter({ hasText: '가이드 저장 실패' }).waitFor()
      assert.equal(await fields.locator('#' + prefix + 'name').inputValue(), name)
      assert.equal(await toast.count(), 0)
      assert.equal(await instructions.inputValue(), content)
      rejectSave = false
      await submit.click()
      assert.equal(await toast.getByRole('status').innerText(), '저장했어요.')
      await toast.getByRole('button').click()
      const body = { source_type: 'GUIDE', name, content }
      const expected = editing ? ['PUT', '/api/sources/7', { ...body, attachment_ids: [] }] : ['POST', '/api/sources', body]
      assert.deepEqual(writes.splice(0), [expected, expected])
      assert.deepEqual(unexpected, [])
      assert.equal(await page.getByText('이 문서에 적용').count(), 0)
      assert.equal(await page.getByLabel('가이드 적용 검토').count(), 0)
      if (embedded) {
        await openGuides()
        const guide = page.getByLabel(name, { exact: true })
        assert.equal(await guide.isChecked(), editing)
        if (!editing) await guide.check()
      } else {
        await page.getByText(content, { exact: true }).waitFor()
        await click('← 소스 목록')
      }
      if (!editing) await click('공유 지침 수정')
    }
  })
}

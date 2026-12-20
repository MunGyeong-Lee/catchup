import { loginFixture, testApi } from './account.cjs'
import assert from 'node:assert/strict'
import { createRequire } from 'node:module'
import { test } from 'node:test'

const browserUrl = process.env.CATCHUP_BROWSER_URL
const playwrightModule = process.env.CATCHUP_PLAYWRIGHT_MODULE
const chromiumPath = process.env.CATCHUP_CHROMIUM
const browserOptions = { skip: !(browserUrl && playwrightModule && chromiumPath)
  && 'Configure the frontend and browser with an empty, disposable Catchup database' }

test('confirms template deletion from list and detail and keeps the correct list page', browserOptions, async () => {
  const { chromium } = createRequire(import.meta.url)(playwrightModule)
  const browser = await chromium.launch({ executablePath: chromiumPath })
  try {
    const page = await browser.newPage()
    await loginFixture(page)
    page.setDefaultTimeout(10000)
    const templatesUrl = new URL('/api/templates', browserUrl)
    const detailsUrl = templateId => new URL(`/api/templates/${templateId}`, browserUrl).href
    const createTemplate = async title => {
      const response = await testApi(page).post(templatesUrl.href, { data: {
        document_type: 'COVER_LETTER',
        title,
        structure: { pages: [{ heading_id: 1, paragraph_ids: [1] }] },
      } })
      assert.equal(response.status(), 201, await response.text())
      return (await response.json()).response.template_id
    }
    const listTitle = '목록에서 삭제할 템플릿'
    const detailTitle = '상세에서 삭제할 템플릿'
    const listId = await createTemplate(listTitle)
    const detailId = await createTemplate(detailTitle)
    let keptId
    for (let index = 1; index <= 9; index += 1) {
      keptId = await createTemplate(`유지할 템플릿 ${index}`)
    }
    const keptTitle = '유지할 템플릿 9'
    const list = page.getByRole('list', { name: '템플릿 목록', exact: true })
    const pagination = page.getByRole('navigation', { name: '템플릿 목록 페이지' })
    const listHeading = page.getByRole('heading', { name: '템플릿', exact: true })
    const confirmation = page.getByRole('dialog')
    const cancel = confirmation.getByRole('button', { name: '취소', exact: true })
    const confirm = confirmation.getByRole('button', { name: '삭제', exact: true })
    const deleteRequests = []
    page.on('request', request => {
      if (request.method() === 'DELETE') deleteRequests.push(request.url())
    })

    await page.goto(browserUrl)
    await page.getByRole('navigation', { name: '소스 카테고리' })
      .getByRole('button', { name: '템플릿', exact: true }).click()
    await list.getByRole('button', { name: keptTitle, exact: true }).waitFor()
    await pagination.getByRole('button', { name: '다음 페이지' }).click()
    const listDelete = list.getByRole('button', { name: `${listTitle} 삭제`, exact: true })
    await listDelete.click()
    assert.equal(await confirmation.getByRole('heading').innerText(), `‘${listTitle}’ 템플릿을 삭제할까요?`)
    await cancel.click()
    await confirmation.waitFor({ state: 'hidden' })
    assert.deepEqual(deleteRequests, [])
    assert.equal((await page.request.get(detailsUrl(listId))).status(), 200)
    assert.ok(await listDelete.evaluate(button => button === document.activeElement))

    await listDelete.click()
    const listDeletion = page.waitForResponse(response => response.url() === detailsUrl(listId)
      && response.request().method() === 'DELETE')
    await confirm.click()
    const listResponse = await listDeletion
    assert.equal(listResponse.status(), 200)
    assert.deepEqual(await listResponse.json(), { error: null, error_message: null, response: null })
    await confirmation.waitFor({ state: 'hidden' })
    await listDelete.waitFor({ state: 'hidden' })
    await page.getByText('템플릿을 삭제했어요.', { exact: true }).waitFor()
    assert.equal((await page.request.get(detailsUrl(listId))).status(), 404)
    assert.equal(await pagination.getByRole('button', { name: '2 페이지', exact: true }).getAttribute('aria-current'),
      'page')
    assert.ok(await listHeading.evaluate(heading => heading === document.activeElement))

    // The detail confirmation uses the last stored title, including after a rename.
    await list.getByRole('button', { name: detailTitle, exact: true }).click()
    const editor = page.getByRole('main').filter({ has: page.getByRole('heading', { name: '템플릿 상세' }) })
    const title = editor.getByLabel('템플릿 제목')
    await title.waitFor()
    const savedTitle = '저장된 새 제목'
    await title.fill(savedTitle)
    const rename = page.waitForResponse(response => response.url() === detailsUrl(detailId)
      && response.request().method() === 'PUT')
    await editor.getByRole('button', { name: '템플릿 저장', exact: true }).click()
    assert.equal((await rename).status(), 200)
    await page.getByText('템플릿을 수정했어요.', { exact: true }).waitFor()

    const unsavedTitle = '저장하지 않은 제목'
    await title.fill(unsavedTitle)
    const detailDelete = editor.getByRole('button', { name: '템플릿 삭제', exact: true })
    await detailDelete.click()
    assert.equal(await confirmation.getByRole('heading').innerText(), `‘${savedTitle}’ 템플릿을 삭제할까요?`)
    await page.keyboard.press('Escape')
    await confirmation.waitFor({ state: 'hidden' })
    assert.equal(await title.inputValue(), unsavedTitle)
    assert.deepEqual(deleteRequests, [detailsUrl(listId)])
    assert.ok(await detailDelete.evaluate(button => button === document.activeElement))

    const failureMessage = '일시적으로 템플릿을 삭제할 수 없어요.'
    const failDelete = route => route.request().method() === 'DELETE' ? route.fulfill({
      status: 500,
      json: { error: 'INTERNAL_ERROR', error_message: failureMessage, response: null },
    }) : route.continue()
    await page.route(detailsUrl(detailId), failDelete)
    await detailDelete.click()
    const failedDeletion = page.waitForResponse(response => response.url() === detailsUrl(detailId)
      && response.request().method() === 'DELETE' && response.status() === 500)
    await confirm.click()
    await failedDeletion
    await confirmation.getByRole('alert').filter({ hasText: failureMessage }).waitFor()
    assert.ok(await confirm.isEnabled())
    const preserved = await page.request.get(detailsUrl(detailId))
    assert.equal(preserved.status(), 200)
    assert.equal((await preserved.json()).response.title, savedTitle)

    // Canceling after a failed request leaves the editor and its unsaved draft intact.
    await cancel.click()
    await confirmation.waitFor({ state: 'hidden' })
    assert.equal(await title.inputValue(), unsavedTitle)
    await page.unroute(detailsUrl(detailId), failDelete)
    await detailDelete.click()
    const holdDeletion = async route => {
      if (route.request().method() === 'DELETE') {
        const deleting = confirmation.getByRole('button', { name: '삭제 중…', exact: true })
        await deleting.waitFor()
        assert.ok(await deleting.isDisabled())
        assert.ok(await cancel.isDisabled())
        await page.keyboard.press('Escape')
        assert.ok(await confirmation.isVisible())
      }
      await route.continue()
    }
    await page.route(detailsUrl(detailId), holdDeletion)
    const retryDeletion = page.waitForResponse(response => response.url() === detailsUrl(detailId)
      && response.request().method() === 'DELETE')
    await confirm.click()
    const detailResponse = await retryDeletion
    assert.equal(detailResponse.status(), 200)
    assert.deepEqual(await detailResponse.json(), { error: null, error_message: null, response: null })
    await page.unroute(detailsUrl(detailId), holdDeletion)

    await confirmation.waitFor({ state: 'hidden' })
    await editor.waitFor({ state: 'hidden' })
    await list.getByRole('button', { name: keptTitle, exact: true }).waitFor()
    assert.equal(await list.getByRole('listitem').count(), 9)
    assert.equal(await pagination.count(), 0)
    assert.ok(await listHeading.evaluate(heading => heading === document.activeElement))
    assert.equal((await page.request.get(detailsUrl(detailId))).status(), 404)
    assert.equal((await page.request.get(detailsUrl(keptId))).status(), 200)
    assert.deepEqual(deleteRequests, [detailsUrl(listId), detailsUrl(detailId), detailsUrl(detailId)])
  } finally {
    await browser.close()
  }
})

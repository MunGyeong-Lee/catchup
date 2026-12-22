import { loginFixture, testApi } from './account.cjs'
import assert from 'node:assert/strict'
import { createRequire } from 'node:module'
import { test } from 'node:test'

const browserUrl = process.env.CATCHUP_BROWSER_URL
const playwrightModule = process.env.CATCHUP_PLAYWRIGHT_MODULE
const chromiumPath = process.env.CATCHUP_CHROMIUM
const browserOptions = { skip: !(browserUrl && playwrightModule && chromiumPath)
  && 'Configure the frontend and browser with an empty, disposable Catchup database' }

test('lists, creates, edits, and reopens templates against the real API', browserOptions, async () => {
  const { chromium } = createRequire(import.meta.url)(playwrightModule)
  const browser = await chromium.launch({ executablePath: chromiumPath })
  try {
    const page = await browser.newPage({ timezoneId: 'Asia/Seoul' })
    await loginFixture(page)
    page.setDefaultTimeout(10000)
    const templatesUrl = new URL('/api/templates', browserUrl)
    const categories = page.getByRole('navigation', { name: '소스 카테고리' })
    const tabs = name => categories.getByRole('button', { name, exact: true })
    const list = page.getByRole('list', { name: '템플릿 목록', exact: true })
    const loading = page.getByText('템플릿을 불러오는 중이에요.', { exact: true })
    const pagination = page.getByRole('navigation', { name: '템플릿 목록 페이지' })
    const listUrl = number => url => url.pathname === templatesUrl.pathname
      && url.searchParams.get('page_number') === String(number)
      && url.searchParams.get('page_size') === '9'

    await page.goto(browserUrl)
    await tabs('자료보관').waitFor()
    const initialPage = page.waitForResponse(response => listUrl(1)(new URL(response.url())))
    await page.route(listUrl(1), async route => {
      await loading.waitFor()
      await route.continue()
    }, { times: 1 })
    await tabs('템플릿').click()
    assert.equal((await initialPage).status(), 200)
    await page.getByRole('heading', { name: '등록된 템플릿이 없어요.' }).waitFor()
    assert.equal(await pagination.count(), 0)

    const title = '목록에서 확인할 자기소개서'
    await page.getByRole('button', { name: '템플릿 생성', exact: true }).click()
    await page.getByRole('heading', { name: '템플릿 작성' }).waitFor()
    await page.getByLabel('문서 유형').selectOption('COVER_LETTER')
    await page.getByLabel('템플릿 제목').fill(title)
    await page.getByRole('button', { name: '문단 추가', exact: true }).click()
    await page.getByRole('button', { name: '문항 추가', exact: true }).click()
    const saved = page.waitForResponse(response => response.url() === templatesUrl.href
      && response.request().method() === 'POST')
    await page.getByRole('button', { name: '템플릿 저장', exact: true }).click()
    const savedResponse = await saved
    assert.equal(savedResponse.status(), 201)
    const { template_id: templateId } = (await savedResponse.json()).response
    await page.locator('.toast-stack').getByText('저장했어요.', { exact: true }).waitFor()
    await page.getByRole('heading', { name: '템플릿 상세' }).waitFor()
    assert.equal(await page.getByText(/저장한 템플릿 번호/).count(), 0)
    await page.getByRole('button', { name: '← 템플릿', exact: true }).click()
    const savedCard = list.getByRole('listitem').filter({ hasText: title })
    await savedCard.getByText('자기소개서', { exact: true }).waitFor()
    assert.match(await savedCard.locator('time').getAttribute('datetime'), /Z$/)
    assert.match(await savedCard.locator('time').innerText(), /\d{4}\. \d{1,2}\. \d{1,2}\./)

    const savedButton = savedCard.getByRole('button', { name: title, exact: true })
    const detailUrl = new URL(`/api/templates/${templateId}`, browserUrl)
    const detailLoading = page.getByRole('status').getByText('템플릿 상세를 불러오는 중이에요.')
    await page.route(detailUrl.href, async route => {
      await detailLoading.waitFor()
      await route.continue()
    }, { times: 1 })
    const detail = page.waitForResponse(response => response.url() === detailUrl.href)
    await savedButton.click()
    assert.equal((await detail).status(), 200)
    const editor = page.getByRole('main').filter({ has: page.getByRole('heading', { name: '템플릿 상세' }) })
    await editor.getByLabel('템플릿 제목').waitFor()
    assert.equal(await editor.getByLabel('템플릿 제목').inputValue(), title)
    assert.equal(await editor.getByLabel('문서 유형').inputValue(), 'COVER_LETTER')
    const heading1 = editor.getByRole('group', { name: '문항 1', exact: true })
    const heading2 = editor.getByRole('group', { name: '문항 2', exact: true })
    const firstParagraphs = heading1.getByRole('list', { name: '문단 순서' }).getByRole('listitem')
    assert.deepEqual(await firstParagraphs.evaluateAll(items => items.map(item => item.dataset.paragraphKey)),
      ['1', '2'])
    assert.equal(await heading2.getByRole('listitem').count(), 1)

    assert.ok(await editor.getByLabel('문서 유형').isDisabled())
    await editor.getByRole('button', { name: '← 템플릿', exact: true }).click()
    await savedButton.waitFor()
    assert.ok(await savedButton.evaluate(button => document.activeElement === button))

    for (let index = 1; index <= 9; index++) {
      const response = await testApi(page).post(templatesUrl.href, { data: {
        document_type: 'COVER_LETTER',
        title: `페이지 검증 템플릿 ${index}`,
        structure: { pages: [{ heading_id: 1, paragraph_ids: [1] }] },
      } })
      assert.equal(response.status(), 201, await response.text())
    }
    await tabs('자료보관').click()
    await tabs('템플릿').click()
    await list.getByRole('button', { name: '페이지 검증 템플릿 9', exact: true }).waitFor()
    assert.equal(await list.getByRole('listitem').count(), 9)
    assert.equal(await list.getByRole('listitem').first().getByRole('heading').innerText(), '페이지 검증 템플릿 9')
    assert.equal(await pagination.getByRole('button', { name: '1 페이지', exact: true }).getAttribute('aria-current'), 'page')
    assert.ok(await pagination.getByRole('button', { name: '이전 페이지' }).isDisabled())

    await page.route(listUrl(2), route => route.fulfill({ status: 503, json: { error: 'INTERNAL_ERROR' } }),
      { times: 1 })
    await pagination.getByRole('button', { name: '다음 페이지' }).click()
    await page.getByRole('alert').getByText('템플릿을 불러오지 못했어요.').waitFor()
    const retryResponse = page.waitForResponse(response => listUrl(2)(new URL(response.url())))
    await page.getByRole('button', { name: '목록 다시 불러오기' }).click()
    assert.equal((await retryResponse).status(), 200)
    await savedCard.waitFor()
    assert.equal(await list.getByRole('listitem').count(), 1)
    assert.equal(await pagination.getByRole('button', { name: '2 페이지', exact: true }).getAttribute('aria-current'), 'page')
    assert.ok(await pagination.getByRole('button', { name: '다음 페이지' }).isDisabled())

    // 문단형을 두 번째 목록 페이지에서 수정하고, 현재 페이지와 카드 포커스를 유지한다.
    await savedButton.click()
    await editor.getByLabel('템플릿 제목').waitFor()
    assert.ok(await editor.getByLabel('문서 유형').isDisabled())
    const titleInput = editor.getByLabel('템플릿 제목')
    await titleInput.scrollIntoViewIfNeeded()
    const bounds = await titleInput.boundingBox()
    const centerY = bounds.y + bounds.height / 2
    await page.mouse.move(bounds.x + bounds.width - 12, centerY)
    await page.mouse.down()
    await page.mouse.move(bounds.x + 80, centerY, { steps: 10 })
    await page.mouse.up()
    const [start, end] = await titleInput.evaluate(input => [input.selectionStart, input.selectionEnd])
    assert.ok(start > 0 && start < end)
    assert.equal(end, title.length)
    const updatedParagraphTitle = title.slice(0, start) + '수정된 자기소개서'
    await page.keyboard.insertText('수정된 자기소개서')
    assert.equal(await titleInput.inputValue(), updatedParagraphTitle)
    await page.goBack()
    await page.getByRole('button', { name: '계속 작업' }).click()
    assert.equal(await titleInput.inputValue(), updatedParagraphTitle)
    await heading2.getByRole('button', { name: '문단 추가' }).click()
    const paragraphSubmit = editor.getByRole('button', { name: '템플릿 저장', exact: true })
    const isParagraphPut = request => request.url() === detailUrl.href && request.method() === 'PUT'
    const isSaving = editor.getByRole('button', { name: '저장 중…' })
    const backToTemplates = editor.getByRole('button', { name: '← 템플릿', exact: true })
    const holdParagraphSave = async route => {
      if (!isParagraphPut(route.request())) {
        await route.continue()
        return
      }
      await isSaving.waitFor()
      assert.ok(await isSaving.isDisabled())
      assert.ok(await backToTemplates.isDisabled())
      assert.ok(await editor.getByLabel('템플릿 제목').isDisabled())
      await route.continue()
    }
    await page.route(detailUrl.href, holdParagraphSave)
    const savedParagraph = page.waitForResponse(response => isParagraphPut(response.request()))
    await paragraphSubmit.click()
    const paragraphResponse = await savedParagraph
    assert.equal(paragraphResponse.status(), 200, await paragraphResponse.text())
    assert.deepEqual(await paragraphResponse.json(), { error: null, error_message: null, response: null })
    const paragraphPayload = paragraphResponse.request().postDataJSON()
    assert.equal(paragraphPayload.document_type, 'COVER_LETTER')
    assert.equal(paragraphPayload.title, updatedParagraphTitle)
    assert.deepEqual(paragraphPayload.structure.pages.map(item => item.paragraph_ids), [[1, 2], [1, 2]])
    await page.unroute(detailUrl.href, holdParagraphSave)
    await page.getByText('저장했어요.', { exact: true }).waitFor()
    await backToTemplates.click()

    const updatedParagraphButton = list.getByRole('button', { name: updatedParagraphTitle, exact: true })
    await updatedParagraphButton.waitFor()
    assert.equal(await savedButton.count(), 0)
    assert.equal(await pagination.getByRole('button', { name: '2 페이지', exact: true }).getAttribute('aria-current'), 'page')
    assert.ok(await updatedParagraphButton.evaluate(button => document.activeElement === button))
    const reopenedParagraph = page.waitForResponse(response => response.url() === detailUrl.href
      && response.request().method() === 'GET' && response.status() === 200)
    await updatedParagraphButton.click()
    const storedParagraph = (await (await reopenedParagraph).json()).response
    assert.equal(storedParagraph.template_id, templateId)
    assert.equal(storedParagraph.title, updatedParagraphTitle)
    assert.deepEqual(storedParagraph.structure, paragraphPayload.structure)
    await editor.getByLabel('템플릿 제목').waitFor()
    assert.equal(await editor.getByLabel('템플릿 제목').inputValue(), updatedParagraphTitle)
    assert.equal(await heading2.getByRole('listitem').count(), 2)
    await backToTemplates.click()

    await pagination.getByRole('button', { name: '이전 페이지' }).click()
    await list.getByRole('button', { name: '페이지 검증 템플릿 9', exact: true }).waitFor()
    assert.ok(await pagination.getByRole('button', { name: '이전 페이지' }).isDisabled())

    const gridTitle = '상세에서 확인할 그리드형 템플릿'
    const registeredGrid = await testApi(page).post(templatesUrl.href, { data: {
      document_type: 'PORTFOLIO',
      title: gridTitle,
      structure: { pages: [
        { orientation: 'LANDSCAPE', blocks: [
          { id: 4, type: 'TEXT', title: '경력', placement: { row: 17, column: 2, column_span: 4, row_span: 2 } },
          { id: 5, type: 'IMAGE_PLACEHOLDER', placement: { row: 1, column: 8, column_span: 3, row_span: 3 } },
        ] },
        { orientation: 'PORTRAIT', blocks: [
          { id: 6, type: 'TEXT', title: '프로젝트', placement: { row: 2, column: 1, column_span: 6, row_span: 1 } },
        ] },
      ] },
    } })
    assert.equal(registeredGrid.status(), 201, await registeredGrid.text())
    const { template_id: gridId } = (await registeredGrid.json()).response
    const gridUrl = new URL(`/api/templates/${gridId}`, browserUrl)
    await tabs('자료보관').click()
    await tabs('템플릿').click()
    const failGridDetail = route => route.fulfill({ status: 503, json: { error: 'INTERNAL_ERROR' } })
    await page.route(gridUrl.href, failGridDetail)
    const gridButton = list.getByRole('button', { name: gridTitle, exact: true })
    const failedGridDetail = page.waitForResponse(response => response.url() === gridUrl.href
      && response.status() === 503)
    await gridButton.click()
    await failedGridDetail
    await editor.getByRole('alert').filter({ hasText: '템플릿 상세를 불러오지 못했어요.' }).waitFor()
    await page.unroute(gridUrl.href, failGridDetail)
    const gridDetail = page.waitForResponse(response => response.url() === gridUrl.href)
    await editor.getByRole('button', { name: '상세 다시 불러오기' }).click()
    assert.equal((await gridDetail).status(), 200)
    await editor.getByLabel('템플릿 제목').waitFor()
    assert.equal(await editor.getByLabel('템플릿 제목').inputValue(), gridTitle)
    assert.equal(await editor.getByLabel('문서 유형').inputValue(), 'PORTFOLIO')
    const firstGridPage = editor.getByRole('group', { name: '페이지 1', exact: true })
    const secondGridPage = editor.getByRole('group', { name: '페이지 2', exact: true })
    assert.equal(await firstGridPage.getByLabel('용지 방향').inputValue(), 'LANDSCAPE')
    assert.equal(await secondGridPage.getByLabel('용지 방향').inputValue(), 'PORTRAIT')
    assert.deepEqual(await firstGridPage.getByLabel('블록 제목').evaluateAll(inputs => inputs.map(input => input.value)),
      ['경력', ''])
    assert.deepEqual(await firstGridPage.getByLabel('블록 유형').evaluateAll(inputs => inputs.map(input => input.value)),
      ['TEXT', 'IMAGE_PLACEHOLDER'])
    assert.equal(await secondGridPage.getByLabel('블록 제목').inputValue(), '프로젝트')
    const gridBlocks = firstGridPage.locator('.template-preview-block')
    assert.equal(await gridBlocks.first().evaluate(block => block.style.gridRow), '17 / span 2')
    assert.equal(await gridBlocks.first().evaluate(block => block.style.gridColumn), '2 / span 4')
    await firstGridPage.getByRole('button', { name: '첫 빈 칸에 블록 추가' }).click()
    assert.deepEqual(await firstGridPage.locator('[data-block-id]').evaluateAll(blocks => blocks.map(block => block.dataset.blockId)),
      ['4', '5', '7'])
    // 실패한 그리드형 저장은 편집 내용을 유지하고 같은 입력으로 다시 저장할 수 있다.
    assert.ok(await editor.getByLabel('문서 유형').isDisabled())
    const updatedGridTitle = '다시 열어 확인할 수정된 그리드형'
    await editor.getByLabel('템플릿 제목').fill(updatedGridTitle)
    await firstGridPage.getByLabel('블록 제목').first().fill('수정된 경력')
    await secondGridPage.getByLabel('용지 방향').selectOption('LANDSCAPE')
    const gridSubmit = editor.getByRole('button', { name: '템플릿 저장', exact: true })
    const isGridPut = request => request.url() === gridUrl.href && request.method() === 'PUT'
    const failGridSave = route => isGridPut(route.request()) ? route.fulfill({
      status: 400,
      json: {
        error: 'VALIDATION_FAILED',
        error_message: '템플릿 수정 내용을 다시 확인해 주세요.',
        response: null,
        field_errors: { title: '테스트 제목 확인 오류' },
      },
    }) : route.continue()
    await page.route(gridUrl.href, failGridSave)
    const failedGridSave = page.waitForResponse(response => isGridPut(response.request()) && response.status() === 400)
    await gridSubmit.click()
    const failedGridResponse = await failedGridSave
    assert.equal(failedGridResponse.status(), 400)
    await editor.getByRole('alert').filter({ hasText: '테스트 제목 확인 오류' }).waitFor()
    await page.getByText('템플릿 수정 내용을 다시 확인해 주세요.', { exact: true }).waitFor()
    assert.equal(await editor.getByLabel('템플릿 제목').inputValue(), updatedGridTitle)
    assert.equal(await firstGridPage.getByLabel('블록 제목').first().inputValue(), '수정된 경력')
    assert.equal(await secondGridPage.getByLabel('용지 방향').inputValue(), 'LANDSCAPE')
    assert.equal(await firstGridPage.getByLabel('블록 제목').count(), 3)
    const unchanged = await page.request.get(gridUrl.href)
    assert.equal(unchanged.status(), 200)
    const unchangedGrid = (await unchanged.json()).response
    assert.equal(unchangedGrid.title, gridTitle)
    assert.equal(unchangedGrid.structure.pages[0].blocks.length, 2)
    assert.equal(unchangedGrid.structure.pages[1].orientation, 'PORTRAIT')
    await page.unroute(gridUrl.href, failGridSave)

    const savedGrid = page.waitForResponse(response => isGridPut(response.request()))
    await gridSubmit.click()
    const gridResponse = await savedGrid
    assert.equal(gridResponse.status(), 200, await gridResponse.text())
    assert.deepEqual(await gridResponse.json(), { error: null, error_message: null, response: null })
    const gridPayload = gridResponse.request().postDataJSON()
    assert.deepEqual(gridPayload, failedGridResponse.request().postDataJSON())
    assert.equal(gridPayload.document_type, 'PORTFOLIO')
    assert.deepEqual(gridPayload.structure.pages[0].blocks.map(block => block.id), [4, 5, 7])
    await backToTemplates.click()
    const updatedGridButton = list.getByRole('button', { name: updatedGridTitle, exact: true })
    await updatedGridButton.waitFor()
    assert.equal(await gridButton.count(), 0)
    const reopenedGrid = page.waitForResponse(response => response.url() === gridUrl.href
      && response.request().method() === 'GET' && response.status() === 200)
    await updatedGridButton.click()
    const storedGrid = (await (await reopenedGrid).json()).response
    assert.equal(storedGrid.template_id, gridId)
    assert.equal(storedGrid.title, updatedGridTitle)
    assert.deepEqual(storedGrid.structure, gridPayload.structure)
    await editor.getByLabel('템플릿 제목').waitFor()
    assert.equal(await editor.getByLabel('템플릿 제목').inputValue(), updatedGridTitle)
    assert.equal(await firstGridPage.getByLabel('블록 제목').first().inputValue(), '수정된 경력')
    assert.equal(await secondGridPage.getByLabel('용지 방향').inputValue(), 'LANDSCAPE')
    await backToTemplates.click()

    const missingUrl = new URL('/api/templates/2147483647', browserUrl)
    const missingDetail = page.waitForResponse(response => [gridUrl.href, missingUrl.href].includes(response.url())
      && response.status() === 404)
    const openMissingTemplate = route => route.continue({ url: missingUrl.href })
    await page.route(gridUrl.href, openMissingTemplate)
    await updatedGridButton.click()
    await missingDetail
    await editor.getByRole('alert').filter({ hasText: '템플릿을 찾을 수 없어요.' }).waitFor()
    await page.unroute(gridUrl.href, openMissingTemplate)
    await editor.getByRole('button', { name: '← 템플릿', exact: true }).click()
    await page.getByRole('button', { name: '템플릿 생성', exact: true }).click()
    await page.getByRole('heading', { name: '템플릿 작성' }).waitFor()
    assert.equal(await page.getByLabel('템플릿 제목').inputValue(), '')
    assert.equal(await page.getByLabel('문서 유형').inputValue(), 'RESUME')
    assert.ok(await page.getByRole('button', { name: '템플릿 저장', exact: true }).isEnabled())
  } finally {
    await browser.close()
  }
})

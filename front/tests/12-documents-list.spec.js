import { browserUrl, requireDisposableApp, launchMockBrowser, mockBrowserUrl } from './browserGuard.cjs'
import { loginFixture, mockAccount, testApi } from './account.cjs'
import assert from 'node:assert/strict'
import { test } from 'node:test'

const playwrightModule = process.env.CATCHUP_PLAYWRIGHT_MODULE
const chromiumPath = process.env.CATCHUP_CHROMIUM
const browserOptions = { skip: !(browserUrl && playwrightModule && chromiumPath)
  && 'Configure the browser and frontend with an empty, disposable Catchup database' }

async function assertNoGuideIdForm(page) {
  assert.equal(await page.getByLabel('저장된 가이드 ID').count(), 0)
  assert.equal(await page.getByRole('button', { name: '가이드 열기', exact: true }).count(), 0)
}

test('lists saved guides, retries a failed request, and returns from page-two detail', browserOptions, async () => {
  const browser = await requireDisposableApp()
  try {
    const page = await browser.newPage()
    await loginFixture(page)
    page.setDefaultTimeout(10000)
    const listUrl = number => url => url.pathname === '/api/documents'
      && url.searchParams.get('page_number') === String(number)
      && url.searchParams.get('page_size') === '20'
    const entry = page.getByRole('navigation', { name: '소스 카테고리' })
      .getByRole('button', { name: '내 문서', exact: true })
    const list = page.getByRole('list', { name: '저장된 가이드', exact: true })
    const pagination = page.getByRole('navigation', { name: '내 문서 페이지' })

    await page.goto(browserUrl)
    await page.route(listUrl(1), async route => {
      await page.getByText('문서를 불러오는 중이에요.', { exact: true }).waitFor()
      await route.fallback()
    }, { times: 1 })
    const emptyResponse = page.waitForResponse(response => listUrl(1)(new URL(response.url())))
    await entry.click()
    assert.equal((await emptyResponse).status(), 200)
    await page.getByRole('heading', { name: '등록된 문서가 없어요.' }).waitFor()
    assert.equal(await pagination.count(), 0)
    await page.getByRole('button', { name: '자료보관', exact: true }).click()

    const { template_id: templateId } = await postFixture(page, '/api/templates', {
      document_type: 'RESUME', title: '내 문서 테스트 템플릿',
      structure: { pages: [{ orientation: 'PORTRAIT', blocks: [
        { id: 1, type: 'TEXT', placement: { row: 1, column: 1, column_span: 12, row_span: 1 } },
      ] }] },
    })
    let firstGuideId
    for (let index = 1; index <= 21; index += 1) {
      const { guid_id: guideId } = await postFixture(page, '/api/documents', {
        guid_type: 'RESUME', template_id: templateId, title: `목록 가이드 ${index}`,
        pages: [{ page_number: 1, blocks: [{ block_id: 1, example: '목록에서 다시 여는 예시' }] }],
      })
      if (index === 1) firstGuideId = guideId
    }

    const firstPageUrl = listUrl(1)
    await page.route(firstPageUrl, route => route.fulfill({ status: 503 }))
    await entry.click()
    await page.getByRole('alert').filter({ hasText: '내 문서를 불러오지 못했어요.' }).waitFor()
    await page.unroute(firstPageUrl)
    await page.getByRole('button', { name: '목록 다시 불러오기' }).click()
    const newest = list.getByRole('listitem').first()
    await newest.getByRole('button', { name: '목록 가이드 21', exact: true }).waitFor()
    await newest.getByText('이력서', { exact: true }).waitFor()
    await newest.getByText('작성 중', { exact: true }).waitFor()
    assert.match(await newest.locator('time').getAttribute('datetime'), /Z$/)
    assert.ok(await newest.locator('time').innerText())
    assert.equal(await list.getByRole('listitem').count(), 20)

    const secondResponse = page.waitForResponse(response => listUrl(2)(new URL(response.url())))
    await pagination.getByRole('button', { name: '다음 페이지' }).click()
    assert.equal((await secondResponse).status(), 200)
    const oldest = list.getByRole('button', { name: '목록 가이드 1', exact: true })
    await oldest.waitFor()
    await page.reload()
    await oldest.waitFor()
    assert.equal(await list.getByRole('listitem').count(), 1)
    const detailResponse = page.waitForResponse(response =>
      new URL(response.url()).pathname === `/api/documents/${firstGuideId}`)
    await oldest.click()
    assert.equal((await detailResponse).status(), 200)
    await page.getByRole('heading', { name: '저장된 가이드' }).waitFor()
    assert.equal(await page.getByLabel('가이드 제목').inputValue(), '목록 가이드 1')
    await assertNoGuideIdForm(page)
    const guideTitle = page.getByLabel('가이드 제목')
    await guideTitle.fill('변경한 가이드')
    await page.goBack()
    await page.getByRole('button', { name: '계속 작업' }).click()
    assert.equal(await guideTitle.inputValue(), '변경한 가이드')
    await page.getByRole('button', { name: '가이드 상세 닫기' }).click()
    await page.getByRole('button', { name: '나가기', exact: true }).click()
    await oldest.waitFor()
    assert.equal(await pagination.getByRole('button', { name: '2 페이지' }).getAttribute('aria-current'), 'page')
    assert.ok(await oldest.evaluate(button => document.activeElement === button))

    await page.getByRole('button', { name: '문서 만들기', exact: true }).click()
    await page.getByRole('heading', { name: '문서 만들기' }).waitFor()
    await page.getByRole('heading', { name: '문서 기본 설정' }).waitFor()
    await assertNoGuideIdForm(page)
    await page.getByRole('combobox', { name: '템플릿', exact: true }).selectOption(String(templateId))
    await page.getByLabel('문서 제목').fill('새 가이드')
    await page.getByRole('button', { name: '직접 작성', exact: true }).click()
    await page.locator('.toast-stack').getByText('저장했어요.', { exact: true }).waitFor()
    await page.getByRole('heading', { name: '저장된 가이드' }).waitFor()
    assert.equal(await page.getByLabel('가이드 제목').inputValue(), '새 가이드')
  } finally {
    await browser.close()
  }
})

async function postFixture(page, path, data) {
  const response = await testApi(page).post(new URL(path, browserUrl).href, { data })
  assert.equal(response.status(), 201, await response.text())
  return (await response.json()).response
}

test('keeps library navigation available on the guide list', { skip: !(mockBrowserUrl && playwrightModule && chromiumPath) }, async () => {
  const browser = await launchMockBrowser()
  try {
    const page = await browser.newPage()
    page.setDefaultTimeout(5000)
    await page.route('**/api/**', route => route.fulfill({
      json: { error: null, response: { items: [], pageNumber: 1, totalPages: 0 } },
    }))
    await page.route('**/api/writing-preferences', route => route.fulfill({
      json: { error: null, response: { revision: 0, personal: {}, templates: {} } },
    }))
    await mockAccount(page)
    await page.goto(mockBrowserUrl)
    const navigation = page.getByRole('navigation', { name: '소스 카테고리' })
    const tab = name => navigation.getByRole('button', { name, exact: true })
    for (const destination of ['AI 설정', '템플릿', '자료보관']) {
      await tab('내 문서').click()
      await page.getByRole('heading', { name: '내 문서', exact: true }).waitFor()
      assert.equal(await navigation.locator('[aria-current="page"]').innerText(), '내 문서')
      assert.deepEqual(await navigation.locator('.career-nav-links button').allTextContents(),
        ['자료보관', '템플릿', '내 문서', 'AI 생성 작업', 'AI 설정'])
      assert.equal(await page.getByRole('button', { name: '보관함으로' }).count(), 0)
      assert.equal(await page.getByRole('group', { name: '소스 유형 필터' }).count(), 0)
      await tab(destination).click()
      await page.getByRole('heading', { name: destination, exact: true }).waitFor()
      assert.equal(await navigation.locator('[aria-current="page"]').innerText(), destination)
    }
    await tab('내 문서').click()
    const createGuide = page.getByRole('main', { name: '내 문서' })
      .getByRole('button', { name: '문서 만들기', exact: true })
    await createGuide.click()
    await page.getByRole('heading', { name: '문서 만들기' }).waitFor()
    await assertNoGuideIdForm(page)
    assert.equal(await page.getByRole('region', { name: 'ChatGPT 연결' }).count(), 0)
    await page.getByRole('button', { name: '문서 만들기 닫기' }).click()
    await createGuide.waitFor()
    assert.ok(await createGuide.evaluate(button => document.activeElement === button))
  } finally {
    await browser.close()
  }
})

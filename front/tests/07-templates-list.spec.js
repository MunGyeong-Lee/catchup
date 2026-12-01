import assert from 'node:assert/strict'
import { createRequire } from 'node:module'
import { test } from 'node:test'

const browserUrl = process.env.CATCHUP_BROWSER_URL
const playwrightModule = process.env.CATCHUP_PLAYWRIGHT_MODULE
const chromiumPath = process.env.CATCHUP_CHROMIUM
const browserOptions = { skip: !(browserUrl && playwrightModule && chromiumPath)
  && 'Configure the frontend and browser with an empty, disposable Catchup database' }

test('loads templates, refreshes after creation, and retries the selected page', browserOptions, async () => {
  const { chromium } = createRequire(import.meta.url)(playwrightModule)
  const browser = await chromium.launch({ executablePath: chromiumPath })
  try {
    const page = await browser.newPage({ timezoneId: 'Asia/Seoul' })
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
    const saved = page.waitForResponse(response => response.url() === templatesUrl.href
      && response.request().method() === 'POST')
    await page.getByRole('button', { name: '템플릿 저장', exact: true }).click()
    const savedResponse = await saved
    assert.equal(savedResponse.status(), 201)
    const { template_id: templateId } = (await savedResponse.json()).response
    await page.getByText(`저장한 템플릿 번호 ${templateId}`).waitFor()
    await page.getByRole('button', { name: '← 템플릿', exact: true }).click()
    const savedCard = list.getByRole('listitem').filter({ hasText: title })
    await savedCard.getByText('자기소개서', { exact: true }).waitFor()
    assert.match(await savedCard.locator('time').getAttribute('datetime'), /Z$/)
    assert.match(await savedCard.locator('time').innerText(), /\d{4}\. \d{1,2}\. \d{1,2}\./)

    const savedButton = savedCard.getByRole('button', { name: title })
    await savedButton.click()
    const dialog = page.getByRole('dialog', { name: title })
    await dialog.getByText(`템플릿 번호 ${templateId}`).waitFor()
    await dialog.getByRole('button', { name: '닫기' }).click()
    await dialog.waitFor({ state: 'hidden' })
    assert.ok(await savedButton.evaluate(button => document.activeElement === button))

    for (let index = 1; index <= 9; index++) {
      const response = await page.request.post(templatesUrl.href, { data: {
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

    await pagination.getByRole('button', { name: '이전 페이지' }).click()
    await list.getByRole('button', { name: '페이지 검증 템플릿 9', exact: true }).waitFor()
    assert.ok(await pagination.getByRole('button', { name: '이전 페이지' }).isDisabled())
  } finally {
    await browser.close()
  }
})

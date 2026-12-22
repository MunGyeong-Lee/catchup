const { loginFixture, testApi } = require('./account.cjs')
const assert = require('node:assert/strict')
const { randomUUID } = require('node:crypto')
const { test } = require('node:test')

// Run explicitly with CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE and CATCHUP_CHROMIUM set.
// The URL must point to a frontend backed by a disposable Catchup database and object store.
const browserUrl = process.env.CATCHUP_BROWSER_URL
const playwrightModule = process.env.CATCHUP_PLAYWRIGHT_MODULE
const chromiumPath = process.env.CATCHUP_CHROMIUM
const configured = browserUrl && playwrightModule && chromiumPath
const pdf = Buffer.from('%PDF-1.7\nCatchup update fixture')

test('edits the three extended source types and preserves a failed multipart draft', {
  skip: configured ? false : 'Configure the disposable frontend, Playwright and Chromium',
}, async () => {
  const { chromium } = require(playwrightModule)
  const browser = await chromium.launch({ executablePath: chromiumPath })
  const page = await browser.newPage()
  await loginFixture(page)
  page.setDefaultTimeout(10000)
  const fixtureIds = []
  const fixtureName = 'Edit regression ' + randomUUID().slice(0, 8)
  const sources = new URL('/api/sources', browserUrl).href
  const button = name => page.getByRole('button', { name, exact: true })
  const requestFor = (sourceId, method, status) => page.waitForResponse(response =>
    new URL(response.url()).pathname === '/api/sources/' + sourceId
    && response.request().method() === method && response.status() === status)

  try {
    const multipart = new FormData()
    multipart.append('source', new Blob([JSON.stringify({
      source_type: 'TARGET_COMPANY', name: fixtureName, company_name: 'Stored company', job_title: 'Stored role',
    })], { type: 'application/json' }), 'source.json')
    multipart.append('requestId', randomUUID())
    for (const filename of ['remove.pdf', 'retain.pdf']) {
      multipart.append('files', new Blob([pdf], { type: 'application/pdf' }), filename)
    }
    const seed = await testApi(page).post(sources, { multipart })
    assert.equal(seed.status(), 201, await seed.text())
    const sourceId = (await seed.json()).response.sourceId
    fixtureIds.push(sourceId)
    const detailUrl = sources + '/' + sourceId
    const original = (await (await page.request.get(detailUrl)).json()).response
    const retainedId = original.attachments.find(attachment => attachment.name === 'retain.pdf').attachmentId

    await page.addInitScript(() => {
      const originalFetch = window.fetch
      window.updateRequestIds = []
      window.updateSourceBodies = []
      window.fetch = (url, options) => {
        if (options?.method === 'PUT' && options.body instanceof FormData) {
          window.updateRequestIds.push(options.body.get('requestId'))
          window.updateSourceBodies.push(options.body.get('source').text().then(JSON.parse))
        }
        return originalFetch(url, options)
      }
    })
    await page.goto(browserUrl)
    await button(fixtureName + ' 수정').click()
    const name = page.locator('#edit-name')
    const company = page.locator('#edit-companyName')
    assert.equal(await name.inputValue(), fixtureName)
    assert.equal(await company.inputValue(), 'Stored company')
    assert.equal(await page.locator('#edit-jobTitle').inputValue(), 'Stored role')

    await company.fill('Updated company')
    const removedFile = page.locator('li').filter({ hasText: 'remove.pdf' })
    await removedFile.getByRole('button', { name: '첨부 삭제' }).click()
    await page.locator('#edit-attachments').setInputFiles({ name: 'replacement.pdf', mimeType: 'application/pdf', buffer: pdf })
    await page.route(detailUrl, route => route.fulfill({
      status: 503, json: { error: 'ATTACHMENT_STORAGE_UNAVAILABLE', error_message: '검증용 저장 실패', response: null },
    }), { times: 1 })
    const failed = requestFor(sourceId, 'PUT', 503)
    await button('수정 저장').click()
    await failed
    await page.getByText('검증용 저장 실패', { exact: true }).waitFor()
    await button('수정 취소').click()
    await button('계속 작업').click()
    assert.equal(await company.inputValue(), 'Updated company')
    assert.equal(await name.inputValue(), fixtureName)
    await removedFile.getByRole('button', { name: '삭제 취소' }).waitFor()
    await page.getByText('replacement.pdf', { exact: false }).waitFor()
    assert.equal((await (await page.request.get(detailUrl)).json()).response.companyName, 'Stored company')

    const saved = requestFor(sourceId, 'PUT', 200)
    await button('수정 저장').click()
    await saved
    await page.locator('.toast-stack').getByText('저장했어요.', { exact: true }).waitFor()
    await page.getByText('Updated company', { exact: true }).waitFor()
    await page.getByText('retain.pdf', { exact: true }).waitFor()
    await page.getByText('replacement.pdf', { exact: true }).waitFor()
    assert.equal(await page.getByText('remove.pdf', { exact: true }).count(), 0)
    const requestIdList = await page.evaluate(() => window.updateRequestIds)
    const sourceBodyList = await page.evaluate(() => Promise.all(window.updateSourceBodies))
    assert.deepEqual(sourceBodyList, Array.from({ length: 2 }, () => ({
      source_type: 'TARGET_COMPANY',
      name: fixtureName,
      company_name: 'Updated company',
      job_title: 'Stored role',
      attachment_ids: [retainedId],
    })))
    assert.equal(requestIdList.length, 2)
    assert.ok(requestIdList[0])
    assert.equal(requestIdList[0], requestIdList[1])
    await button('← 소스 목록').click()

    const updatedDetail = (await (await page.request.get(detailUrl)).json()).response
    const attachmentIds = updatedDetail.attachments.map(attachment => attachment.attachmentId)
    assert.equal(attachmentIds.length, 2)
    assert.ok(attachmentIds.includes(retainedId))

    for (const [sourceType, label, value] of [
      ['WRITING_STYLE', '문체 및 어투', 'Use short sentences.'],
      ['OTHER_TEXT', '기타', 'Reference notes.'],
    ]) {
      await button(fixtureName + ' 수정').click()
      await page.locator('#edit-source-type').click()
      await page.getByRole('option', { name: label, exact: true }).click()
      await page.locator('#edit-content').fill(value)
      const updated = requestFor(sourceId, 'PUT', 200)
      await button('수정 저장').click()
      const response = await updated
      assert.deepEqual(response.request().postDataJSON(), {
        source_type: sourceType, name: fixtureName, content: value, attachment_ids: attachmentIds,
      })
      await button('← 소스 목록').click()
      await button(fixtureName + ' 수정').click()
      assert.equal(await page.locator('#edit-content').inputValue(), value)
      await page.getByText('retain.pdf', { exact: false }).waitFor()
      await page.getByText('replacement.pdf', { exact: false }).waitFor()
      await button('← 소스 목록').click()
    }

    await button(fixtureName + ' 수정').click()
    await page.locator('#edit-source-type').click()
    await page.getByRole('option', { name: '자격증', exact: true }).click()
    const certificateName = page.locator('#edit-details-name')
    await certificateName.fill('검증 자격증')
    await page.locator('#edit-issuedOn').fill('2026-11-01')

    for (const filename of ['retain.pdf', 'replacement.pdf']) {
      await page.locator('li').filter({ hasText: filename }).getByRole('button', { name: '첨부 삭제' }).click()
    }
    await page.route(detailUrl, route => {
      const payload = route.request().postDataJSON()
      delete payload.certificate_name
      return route.continue({ postData: JSON.stringify(payload) })
    }, { times: 1 })
    const rejected = requestFor(sourceId, 'PUT', 400)
    await button('수정 저장').click()
    const error = await (await rejected).json()
    assert.equal(error.error, 'VALIDATION_FAILED')
    assert.ok(error.field_errors.certificateName)
    await page.locator('#edit-details-name-error').waitFor()
    assert.equal(await certificateName.inputValue(), '검증 자격증')

    await page.route(detailUrl, route => {
      const payload = route.request().postDataJSON()
      payload.attachment_ids = [randomUUID()]
      return route.continue({ postData: JSON.stringify(payload) })
    }, { times: 1 })
    const invalidAttachment = requestFor(sourceId, 'PUT', 400)
    await button('수정 저장').click()
    const attachmentError = await (await invalidAttachment).json()
    assert.equal(attachmentError.error, 'VALIDATION_FAILED')
    assert.ok(attachmentError.field_errors.attachmentIds)
    await page.getByRole('alert').filter({ hasText: attachmentError.field_errors.attachmentIds }).waitFor()

    const allRemoved = requestFor(sourceId, 'PUT', 200)
    await button('수정 저장').click()
    assert.deepEqual((await allRemoved).request().postDataJSON(), {
      source_type: 'CERTIFICATION', name: fixtureName, certificate_name: '검증 자격증',
      issued_on: '2026-11-01', attachment_ids: [],
    })
    await page.getByText('검증 자격증', { exact: true }).waitFor()
    const finalDetail = (await (await page.request.get(detailUrl)).json()).response
    assert.equal(finalDetail.certificateName, '검증 자격증')
    assert.equal(finalDetail.issuedOn, '2026-11-01')
    assert.deepEqual(finalDetail.attachments, [])
  } finally {
    try {
      for (const sourceId of fixtureIds) await testApi(page).delete(sources + '/' + sourceId)
    } finally {
      await browser.close()
    }
  }
})

test('registers source fields in snake_case in both JSON and multipart requests', {
  skip: configured ? false : 'Configure the disposable frontend, Playwright and Chromium',
}, async () => {
  const { chromium } = require(playwrightModule)
  const browser = await chromium.launch({ executablePath: chromiumPath })
  const page = await browser.newPage()
  await loginFixture(page)
  page.setDefaultTimeout(10000)
  const sourceIds = []
  const sources = new URL('/api/sources', browserUrl).href
  const fixtureName = 'Registration regression ' + randomUUID().slice(0, 8)
  const register = () => page.getByRole('button', { name: '소스 등록', exact: true }).click()
  const registrationResponse = status => page.waitForResponse(response =>
    response.url() === sources && response.request().method() === 'POST' && response.status() === status)

  try {
    await page.addInitScript(() => {
      const originalFetch = window.fetch
      window.multipartSourceBodies = []
      window.fetch = (url, options) => {
        if (url === '/api/sources' && options?.method === 'POST' && options.body instanceof FormData) {
          window.multipartSourceBodies.push(options.body.get('source').text().then(JSON.parse))
        }
        return originalFetch(url, options)
      }
    })
    await page.goto(browserUrl)
    await register()
    await page.locator('#source-type').click()
    await page.getByRole('option', { name: '자격증', exact: true }).click()
    const fillSource = async name => {
      await page.locator('#name').fill(name)
      await page.locator('#details-name').fill('검증 자격증')
      await page.locator('#issuedOn').fill('2026-11-01')
    }
    await fillSource(fixtureName)

    await page.route(sources, route => {
      const payload = route.request().postDataJSON()
      delete payload.certificate_name
      return route.continue({ postData: JSON.stringify(payload) })
    }, { times: 1 })
    const rejected = registrationResponse(400)
    await register()
    const error = await (await rejected).json()
    assert.equal(error.error, 'VALIDATION_FAILED')
    assert.ok(error.field_errors.certificateName)
    await page.locator('#details-name-error').waitFor()
    assert.equal(await page.locator('#details-name').inputValue(), '검증 자격증')

    const jsonSaved = registrationResponse(201)
    await register()
    const jsonResponse = await jsonSaved
    await page.locator('.toast-stack').getByText('저장했어요.', { exact: true }).waitFor()
    await page.locator('.toast-bar[data-kind="success"] button').click()
    sourceIds.push((await jsonResponse.json()).response.sourceId)
    assert.deepEqual(jsonResponse.request().postDataJSON(), {
      source_type: 'CERTIFICATION', name: fixtureName, certificate_name: '검증 자격증', issued_on: '2026-11-01',
    })

    const multipartName = fixtureName + ' with attachment'
    await page.getByRole('button', { name: '← 소스 목록' }).click()
    await register()
    await page.locator('#source-type').click()
    await page.getByRole('option', { name: '자격증', exact: true }).click()
    await fillSource(multipartName)
    await page.locator('#attachments').setInputFiles({ name: 'registration.pdf', mimeType: 'application/pdf', buffer: pdf })
    const multipartSaved = registrationResponse(201)
    await register()
    const multipartResponse = await multipartSaved
    await page.locator('.toast-stack').getByText('저장했어요.', { exact: true }).waitFor()
    const multipartId = (await multipartResponse.json()).response.sourceId
    sourceIds.push(multipartId)
    assert.deepEqual(await page.evaluate(() => Promise.all(window.multipartSourceBodies)), [{
      source_type: 'CERTIFICATION', name: multipartName, certificate_name: '검증 자격증', issued_on: '2026-11-01',
    }])
    const detail = (await (await page.request.get(sources + '/' + multipartId)).json()).response
    assert.equal(detail.sourceType, 'CERTIFICATION')
    assert.equal(detail.certificateName, '검증 자격증')
    assert.equal(detail.issuedOn, '2026-11-01')
    assert.equal(detail.attachments[0].name, 'registration.pdf')
  } finally {
    try {
      for (const sourceId of sourceIds) await testApi(page).delete(sources + '/' + sourceId)
    } finally {
      await browser.close()
    }
  }
})

const { loginFixture, testApi } = require('./account.cjs')
const assert = require('node:assert/strict')
const { test } = require('node:test')
const { randomUUID } = require('node:crypto')

const { CATCHUP_BROWSER_URL, CATCHUP_PLAYWRIGHT_MODULE, CATCHUP_CHROMIUM } = process.env
const configured = CATCHUP_BROWSER_URL && CATCHUP_PLAYWRIGHT_MODULE && CATCHUP_CHROMIUM && process.env.CATCHUP_PHOTO_E2E === '1'

test('image transforms, replacement and removal stay local to each template or guide', {
  skip: configured ? false : 'Set CATCHUP_PHOTO_E2E=1 and configure a disposable server with Chromium.',
  timeout: 90000,
}, async t => {
  const { chromium } = require(CATCHUP_PLAYWRIGHT_MODULE)
  const browser = await chromium.launch({ executablePath: CATCHUP_CHROMIUM })
  const page = await browser.newPage({ baseURL: CATCHUP_BROWSER_URL, viewport: { width: 1440, height: 1050 } })
  await loginFixture(page)
  page.setDefaultTimeout(7000)
  const failures = []
  page.on('pageerror', error => failures.push(error.message))
  const title = '사진 ' + randomUUID().slice(0, 8)
  const button = (name, scope = page) => scope.getByRole('button', { name, exact: true })
  const tools = page.locator('.photo-tools')
  const click = name => button(name, tools).click()
  const block = page.getByLabel('블록 배치 용지').first().locator('[data-block-id]').first()
  const edit = async () => {
    await block.dblclick()
    await tools.waitFor()
  }
  async function request(method, path, data) {
    const response = await testApi(page).fetch(path, { method, data })
    const json = await response.json()
    assert.ok(response.ok(), JSON.stringify(json))
    return json.response
  }
  let templatePath
  let guidePath
  t.after(async () => {
    try {
      if (guidePath) await request('DELETE', guidePath)
      if (templatePath) await request('DELETE', templatePath)
    } finally {
      await browser.close()
    }
  })
  async function upload(width, height) {
    const src = await page.evaluate(([width, height]) => {
      const canvas = document.createElement('canvas')
      canvas.width = width
      canvas.height = height
      const context = canvas.getContext('2d')
      context.fillStyle = 'red'
      context.fillRect(0, 0, width, height)
      context.fillStyle = 'blue'
      context.fillRect(0, 0, width / 2, height / 2)
      return canvas.toDataURL()
    }, [width, height])
    await tools.getByLabel('이미지 파일').setInputFiles({
      name: 'photo.png', mimeType: 'image/png', buffer: Buffer.from(src.split(',')[1], 'base64'),
    })
    await tools.locator('img[src="' + src + '"]').waitFor()
    return src
  }
  await page.goto('/')
  await button('템플릿', page.getByRole('navigation', { name: '소스 카테고리' })).click()
  await button('템플릿 생성').click()
  await page.getByLabel('템플릿 제목').fill(title)
  await page.getByLabel('문서 유형').selectOption('PORTFOLIO')
  await button('블록 추가').click()
  await page.getByLabel('블록 제목').fill('프로필')
  await page.getByLabel('블록 유형').selectOption('IMAGE_PLACEHOLDER')
  await button('이미지 편집').click()
  const landscape = await upload(160, 60)
  assert.equal(await button('중앙', tools).getAttribute('aria-pressed'), 'true')
  await click('채우기')
  await click('오른쪽 아래')
  await click('90° 회전')
  await click('좌우 반전')
  await tools.getByLabel('확대·축소').press('End')
  await tools.getByLabel('투명도').press('ArrowRight')
  await tools.getByLabel('원형으로 자르기').check()
  const frame = await block.locator('.photo-frame').boundingBox()
  await page.mouse.move(frame.x + frame.width / 2, frame.y + frame.height / 2)
  await page.mouse.down()
  await page.mouse.move(frame.x + frame.width / 2, frame.y + frame.height / 2 + 10, { steps: 4 })
  await page.mouse.up()
  await click('적용')
  await edit()
  await click('초기화')
  assert.equal(await tools.getByLabel('확대·축소').inputValue(), '100')
  await click('취소')
  const [created] = await Promise.all([
    page.waitForResponse(response => response.request().method() === 'POST' && new URL(response.url()).pathname === '/api/templates'),
    button('템플릿 저장').click(),
  ])
  const result = await created.json()
  assert.ok(created.ok(), JSON.stringify(result))
  const templateId = result.response.template_id
  templatePath = '/api/templates/' + templateId
  const template = await request('GET', templatePath)
  const blockId = template.structure.pages[0].blocks[0].id
  const photo = structure => structure.pages[0].design.blocks[blockId].photo
  const saved = photo(template.structure)
  assert.equal(saved.src, landscape)
  assert.deepEqual([saved.fit, saved.alignment, saved.rotation, saved.flipX, saved.zoom, saved.opacity, saved.circle],
    ['COVER', 8, 90, true, 5, 0.99, true])
  assert.ok(saved.offsetY > 0)
  const guide = await request('POST', '/api/documents', {
    template_id: templateId, title, guid_type: 'PORTFOLIO', pages: [{ page_number: 1, blocks: [{ block_id: blockId }] }],
  })
  guidePath = '/api/documents/' + guide.guid_id
  const guidePhoto = async () => photo((await request('GET', guidePath)).template_structure)
  assert.deepEqual(await guidePhoto(), saved)
  await button('← 템플릿').click()
  await button('가이드 목록').click()
  await button(title).click()
  await button('이미지 교체 및 편집').click()
  const portrait = await upload(60, 160)
  await click('늘리기')
  await click('상하 반전')
  await tools.getByLabel('모서리').press('End')
  await click('적용')
  const [savedGuide] = await Promise.all([
    page.waitForResponse(response => new URL(response.url()).pathname === guidePath + '/design'),
    button('가이드 저장').click(),
  ])
  assert.ok(savedGuide.ok(), await savedGuide.text())
  const replacement = await guidePhoto()
  assert.deepEqual([replacement.src, replacement.fit, replacement.flipY, replacement.radius], [portrait, 'STRETCH', true, 50])
  assert.deepEqual(photo((await request('GET', templatePath)).structure), saved)
  for (const format of ['PDF', 'DOCX']) {
    const response = await testApi(page).post(guidePath + '/export', { data: { format } })
    assert.ok(response.ok(), format + ' ' + response.status())
    assert.ok((await response.body()).length > 1000)
  }
  await edit()
  await click('이미지 제거')
  await click('적용')
  assert.equal(await block.locator('img').count(), 0)
  await button('이미지 첨부').click()
  await upload(70, 90)
  await click('취소')
  await button('이미지 첨부').waitFor()
  assert.equal(await block.locator('img').count(), 0)
  assert.deepEqual(failures, [])
})

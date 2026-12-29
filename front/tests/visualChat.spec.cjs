const { test } = require('node:test')
const assert = require('node:assert/strict')
const { randomUUID } = require('node:crypto')
const { mkdtemp, writeFile } = require('node:fs/promises')
const { tmpdir } = require('node:os')
const { join } = require('node:path')
const { browserUrl, requireDisposableApp } = require('./browserGuard.cjs')
const { loginFixture, testApi } = require('./account.cjs')

const requestText = '프로필 레퍼런스를 참고해서 1페이지를 작성해 줘'

// Both images are synthetic. Only the reference has the teal corner checked by the provider double.
async function createImages(page) {
  return page.evaluate(() => {
    const canvas = document.createElement('canvas')
    canvas.width = 176
    canvas.height = 220
    const brush = canvas.getContext('2d')
    brush.fillStyle = '#dddfeb'
    brush.fillRect(0, 0, 176, 220)
    brush.fillStyle = '#43588c'
    for (const [y, radius] of [[78, 45], [218, 82]]) {
      brush.beginPath()
      brush.arc(88, y, radius, 0, Math.PI * 2)
      brush.fill()
    }
    const photo = canvas.toDataURL()
    const reference = document.createElement('canvas')
    reference.width = 840
    reference.height = 1188
    const ctx = reference.getContext('2d')
    ctx.fillStyle = 'white'
    ctx.fillRect(0, 0, 840, 1188)
    ctx.drawImage(canvas, 60, 60)
    ctx.fillStyle = '#058888'
    ctx.fillRect(0, 0, 60, 80)
    ctx.fillStyle = '#d9dce0'
    ctx.fillRect(268, 148, 472, 2)
    ctx.fillRect(60, 596, 680, 2)
    ctx.fillStyle = '#252935'
    ctx.font = '48px sans-serif'
    ctx.fillText('김예시', 268, 120)
    ctx.fillText('Profile', 60, 560)
    ctx.font = '18px sans-serif'
    ctx.fillText('지원동기 · 예시 문구', 268, 200)
    ctx.fillText('소개 · 제품에 대한 생각과 관심 분야를 소개합니다.', 60, 350)
    ctx.fillText('경험', 60, 650)
    ctx.fillText('기술', 420, 650)
    return [photo, reference.toDataURL()]
  }).then(images => images.map(url => Buffer.from(url.split(',')[1], 'base64')))
}

async function preparePage(page, reference, photo) {
  const multipart = new FormData()
  multipart.append('source', new Blob([JSON.stringify({ source_type: 'REFERENCE', name: '프로필' })],
    { type: 'application/json' }), 'source.json')
  multipart.append('requestId', randomUUID())
  multipart.append('files', new Blob([reference], { type: 'image/png' }), 'profile.png')
  const result = await testApi(page).post('/api/sources', { multipart })
  assert.equal(result.status(), 201)
  const sourceIds = [(await result.json()).response.sourceId]
  const facts = '이서윤\n지원동기 · 누구나 쉽게 쓰는 서비스를 만들고 싶습니다.\n'
    + '소개 · 사용자 인터뷰와 실험으로 제품의 사용성을 개선합니다.\n경험 · 디자인 연구\n기술 · 프로토타이핑'
  for (const [type, name, content] of [
    ['OTHER_TEXT', '지원자 정보', facts],
    ['GUIDE', '표현 지침', '지원동기와 소개는 존댓말로 작성하세요.'],
  ]) {
    const saved = await testApi(page).post('/api/sources', { data: { source_type: type, name, content } })
    assert.equal(saved.status(), 201)
    sourceIds.push((await saved.json()).response.sourceId)
  }
  const click = name => page.getByRole('button', { name, exact: true }).click()
  await page.goto(browserUrl)
  await click('내 문서')
  await click('새 문서 만들기')
  for (const [category, name] of [[/^레퍼런스/, '프로필'], [/^소스/, '지원자 정보'], [/^가이드/, '표현 지침']]) {
    await page.locator('.document-settings').getByRole('button', { name: category }).click()
    await page.getByLabel(name, { exact: true }).check()
    await click('완료')
  }
  await click('이미지 추가')
  const chooser = page.waitForEvent('filechooser')
  await click('이미지 선택')
  await (await chooser).setFiles({ name: 'photo.png', mimeType: 'image/png', buffer: photo })
  await page.locator('.de-stage img').evaluate(image => image.decode())
  await page.locator('.de-stage').click({ position: { x: 5, y: 5 } })
  return sourceIds
}

// Hold the real isolated SSE response at the reader boundary while measuring the initial edit.
async function holdReview(page) {
  await page.evaluate(() => {
    const fetchRequest = window.fetch
    window.fetch = async (...args) => {
      const [url, options] = args
      if (url !== '/api/documents/chat' || JSON.parse(options.body).context.visual?.phase !== 'review') {
        return fetchRequest(...args)
      }
      window.fetch = fetchRequest
      const response = await fetchRequest(...args)
      await new Promise((resolve, reject) => {
        window.releaseReview = resolve
        options.signal.addEventListener('abort', () => reject(options.signal.reason), { once: true })
      })
      return response
    }
  })
}

async function checkTransmission(page, requests, sourceIds, message) {
  assert.equal(requests.length, 2)
  const [initial, review] = requests
  assert.notEqual(initial.requestId, review.requestId)
  assert.equal(initial.sessionId, review.sessionId)
  assert.equal(initial.message, message)
  assert.equal(initial.content.pages[0].blocks.length, 1)
  assert.equal(review.content.pages[0].blocks.length, 9)
  assert.ok(initial.context.visual.pageImage !== review.context.visual.pageImage)
  for (const [index, request] of requests.entries()) {
    assert.match(request.requestId, /^[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}$/i)
    assert.deepEqual(request.context.sourceIds, sourceIds)
    const visual = request.context.visual
    assert.equal(visual.phase, index ? 'review' : 'initial')
    assert.equal(visual.pageId, initial.content.pages[0].pageId)
    assert.equal(request.selection.pageId, visual.pageId)
    assert.ok(!request.selection.blockId)
    assert.ok(Array.isArray(visual.diagnostics) && visual.diagnostics.length <= 20)
    assert.ok(visual.diagnostics.every(item => typeof item === 'string' && item.length <= 160))
    assert.ok(visual.pageImage.startsWith('data:image/jpeg;base64,'))
    const bytes = Buffer.from(visual.pageImage.split(',')[1], 'base64')
    assert.ok(bytes.length <= 512 * 1024 && bytes.readUInt16BE() === 0xffd8)
    const longest = await page.evaluate(async url => {
      const image = new Image()
      image.src = url
      await image.decode()
      return Math.max(image.naturalWidth, image.naturalHeight)
    }, visual.pageImage)
    assert.ok(longest > 0 && longest <= 1280)
  }
}

async function checkLayout(stage) {
  const blocks = await stage.locator('.de-block').evaluateAll(items => items.map(item => {
    const { left, right, top, bottom, width, height } = item.getBoundingClientRect()
    const style = getComputedStyle(item)
    return { left, right, top, bottom, width, height, color: style.color, size: parseFloat(style.fontSize),
      text: item.innerText, image: Boolean(item.querySelector('img')), line: Boolean(item.querySelector('.de-line')) }
  }))
  const [photo, title, line, reason, intro, profile, divider, left, right] = blocks
  assert.equal(blocks.length, 9)
  assert.ok(photo.image && photo.right < title.left && title.size > reason.size * 2)
  assert.equal(title.text, '이서윤')
  assert.match(reason.text, /지원동기/)
  assert.ok(title.bottom < line.top && line.bottom < reason.top && reason.left > photo.right)
  assert.ok(intro.top > photo.bottom && intro.width > photo.width + reason.width)
  assert.match(intro.text, /소개/)
  assert.equal(profile.text, 'Profile')
  assert.ok(profile.top > intro.bottom && profile.size > intro.size * 2 && profile.bottom < divider.top)
  assert.ok(left.top > divider.bottom && left.top === right.top && left.right < right.left)
  for (const rule of [line, divider]) {
    assert.ok(rule.line && rule.height > 0 && rule.height < 3)
    assert.equal(rule.color, 'rgb(217, 220, 224)')
  }
}

test('visual chat uses real isolated document requests and a scripted provider, not live AI',
  { skip: !browserUrl }, async t => {
    const browser = await requireDisposableApp()
    t.after(() => browser.close())
    const evidence = await mkdtemp(join(tmpdir(), 'catchup-visual-'))
    t.diagnostic('Synthetic reference and editor screenshots ' + evidence)
    for (const scenario of ['보정', '유지', '실패', '중단']) {
      await t.test(scenario, async run => {
        const page = await browser.newPage({ viewport: { width: 1700, height: 1080 } })
        run.after(() => page.context().close())
        page.setDefaultTimeout(15000)
        await loginFixture(page)
        const [photo, reference] = await createImages(page)
        const sourceIds = await preparePage(page, reference, photo)
        const requests = []
        page.on('request', request => {
          if (request.url() === browserUrl + '/api/documents/chat' && request.method() === 'POST') {
            requests.push(request.postDataJSON())
          }
        })
        await holdReview(page)
        const message = scenario === '보정' ? requestText : requestText + ' ' + scenario
        const click = name => page.getByRole('button', { name, exact: true }).click()
        const stage = page.locator('.de-stage')
        await page.getByLabel('메시지').fill(message)
        await click('보내기')
        await page.waitForFunction(() => typeof window.releaseReview === 'function')
        await checkTransmission(page, requests, sourceIds, message)
        const clipped = () => stage.locator('.de-text').first().evaluate(item => {
          const text = item.querySelector('.ProseMirror') ?? item
          return text.scrollHeight > item.clientHeight + 1
        })
        assert.equal(await clipped(), scenario !== '유지')
        if (scenario === '보정') {
          assert.ok(requests[1].context.visual.diagnostics.length > 0)
          await writeFile(join(evidence, 'reference.png'), reference)
          await stage.screenshot({ path: join(evidence, 'initial.png') })
        }
        if (scenario === '중단') await click('중단')
        else await page.evaluate(() => window.releaseReview())
        await page.getByRole('button', { name: '보내기', exact: true }).waitFor()
        assert.equal(requests.length, 2)
        assert.equal(await page.locator('.document-chat .user-message').count(), 1)
        const restored = scenario === '실패' || scenario === '중단'
        if (restored) {
          const alert = page.locator('.document-chat').getByRole('alert')
          await alert.waitFor()
          assert.match(await alert.innerText(), scenario === '실패' ? /다시 시도/ : /중단/)
          assert.equal(await stage.locator('.de-block').count(), 1)
          assert.equal(await page.getByRole('button', { name: 'AI 수정 취소' }).count(), 0)
        } else {
          if (scenario === '유지') await page.getByText('수정 없음', { exact: true }).waitFor()
          assert.equal(await clipped(), false)
          await checkLayout(stage)
          if (scenario === '보정') await stage.screenshot({ path: join(evidence, 'corrected.png') })
          if (scenario === '유지') {
            await click('AI 수정 취소')
            assert.equal(await stage.locator('.de-block').count(), 1)
          }
        }
        const saved = page.waitForResponse(response => response.url() === browserUrl + '/api/documents'
          && response.request().method() === 'POST')
        await click('저장')
        const response = await saved
        assert.equal(response.status(), 201)
        const blocks = (await response.json()).response.content.pages[0].blocks
        const original = requests[0].content.pages[0].blocks[0]
        assert.equal(blocks[0].blockId, original.blockId)
        if (scenario === '보정') {
          assert.equal(blocks.length, 9)
          assert.equal(blocks[1].height, 20)
        } else {
          assert.deepEqual(blocks, [{ ...original, assetId: blocks[0].assetId }])
        }
      })
    }
  })

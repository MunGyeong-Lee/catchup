import assert from 'node:assert/strict'
import { test } from 'node:test'
import { createHash } from 'node:crypto'
import { launchMockBrowser, mockBrowserUrl } from './browserGuard.cjs'
import { mockAccount } from './account.cjs'
import { createDraft } from '../src/document/workspace/documents.js'

// Build with VITE_CATCHUP_DOCUMENTS_ENABLED=true. Same fixture as comparesMixedTextAcrossDownloads.
test('문서 편집기의 실제 웹 글꼴과 하단 두 줄, 자기소개서 답변 복사를 확인한다', {
  skip: !mockBrowserUrl,
}, async t => {
  const browser = await launchMockBrowser()
  t.after(() => browser.close())
  const page = await browser.newPage({ viewport: { width: 1500, height: 1200 } })
  page.setDefaultTimeout(5000)
  const client = await page.context().newCDPSession(page)
  await client.send('DOM.enable')
  await client.send('CSS.enable')
  await client.send('CSS.setLocalFontsEnabled', { enabled: false })
  const files = []
  page.on('response', response => {
    if (response.url().endsWith('.ttf')) files.push(response)
  })
  const resume = { ...createDraft(), documentId: 1, revision: 0, title: '혼합 검증' }
  resume.content.pages[0].blocks = ['sans-serif', 'serif', 'monospace'].map((fontFamily, index) => ({
    blockId: crypto.randomUUID(), type: 'TEXT', fontFamily, x: index * 20, y: 255.35,
    width: 9.5, height: 11.65, text: '한A1글B2',
  }))
  const letter = { ...createDraft('COVER_LETTER'), documentId: 2, revision: 0, title: '복사 검증' }
  const answer = '한A1글B2\n'.repeat(43) + '글B2'
  letter.content.questions.push({ questionId: crypto.randomUUID(), question: '한'.repeat(50) + '한A1글B2', answer, maxLength: 500 })
  const items = [resume, letter]
  await page.route(mockBrowserUrl + '/api/**', route => {
    const path = new URL(route.request().url()).pathname
    const response = items.find(item => path === '/api/documents/' + item.documentId)
      ?? { items: path === '/api/documents' ? items : [], pageNumber: 1, totalPages: 1, totalElements: 2, pageSize: 20 }
    return route.fulfill({ json: { error: null, response } })
  })
  await mockAccount(page)
  await page.goto(mockBrowserUrl)
  const click = name => page.getByRole('button', { name, exact: true }).click()
  await click('내 문서')
  await page.getByText(resume.title, { exact: true }).click()
  await page.locator('.ProseMirror').last().waitFor()
  await page.evaluate(async () => { await document.fonts.ready })
  const { root } = await client.send('DOM.getDocument')
  const { nodeIds } = await client.send('DOM.querySelectorAll', { nodeId: root.nodeId, selector: '.ProseMirror' })
  assert.equal(nodeIds.length, 3)
  assert.equal(files.length, 3, '각 TTF를 한 번씩만 수신해야 합니다')
  for (const response of files) {
    assert.equal(response.status(), 200)
    assert.equal(response.request().resourceType(), 'font')
    const bytes = await response.body()
    t.diagnostic([new URL(response.url()).pathname, response.request().resourceType(), response.status(), bytes.length,
      createHash('sha256').update(bytes).digest('hex')].join(' '))
  }
  assert.equal(new Set(files.map(file => file.url())).size, 3)
  for (const [index, nodeId] of nodeIds.entries()) {
    const { fonts } = await client.send('CSS.getPlatformFontsForNode', { nodeId })
    const result = await page.locator('.ProseMirror').nth(index).evaluate(element => {
      const sheet = element.closest('.de-paper')
      const paper = sheet.getBoundingClientRect()
      const scale = new DOMMatrixReadOnly(getComputedStyle(sheet).transform).a
      const millimetersPerPixel = 25.4 / (96 * scale)
      const box = element.getBoundingClientRect()
      const lines = {}
      const range = document.createRange()
      const text = document.createTreeWalker(element, NodeFilter.SHOW_TEXT).nextNode()
      for (let i = 0; i < text.length; i++) {
        range.setStart(text, i)
        range.setEnd(text, i + 1)
        const top = range.getBoundingClientRect().top
        lines[top] = (lines[top] ?? '') + text.data[i]
      }
      return { lines: Object.values(lines), weight: getComputedStyle(element).fontWeight,
        x: (box.x - paper.x) * millimetersPerPixel, y: (box.y - paper.y) * millimetersPerPixel,
        bottom: (box.bottom - paper.y) * millimetersPerPixel, overflow: element.scrollHeight - element.clientHeight }
    })
    t.diagnostic(JSON.stringify({ fonts, result }))
    assert.equal(fonts.length, 1)
    assert.ok(fonts[0].isCustomFont)
    assert.ok(fonts[0].postScriptName.includes(['NotoSansKR', 'NanumMyeongjo', 'NanumGothicCoding'][index]))
    assert.equal(result.weight, '400')
    assert.deepEqual(result.lines, ['한A1', '글B2'])
    assert.ok(Math.abs(result.x - 15 - index * 20) < 0.02 && Math.abs(result.y - 270.35) < 0.02)
    assert.ok(result.bottom <= 282.01 && result.bottom > 281.98)
    assert.equal(result.overflow, 0)
  }
  const transfers = await page.evaluate(() => performance.getEntriesByType('resource')
    .filter(entry => entry.name.endsWith('.ttf'))
    .map(({ name, initiatorType, transferSize, encodedBodySize }) => ({
      file: new URL(name).pathname, initiatorType, transferSize, encodedBodySize,
    })))
  t.diagnostic(JSON.stringify(transfers))
  assert.equal(transfers.length, 3)
  assert.ok(transfers.every(entry => entry.initiatorType === 'css' && entry.encodedBodySize > 0))
  const licenses = await page.locator('.document-editor a[download]').evaluateAll(links =>
    Promise.all(links.map(async link => {
      const response = await fetch(link.href)
      return [link.textContent, response.status, (await response.text()).includes('SIL OPEN FONT LICENSE')]
    })))
  assert.deepEqual(licenses, ['Noto Sans KR', 'Nanum Myeongjo', 'Nanum Gothic Coding'].map(name => [name, 200, true]))
  if (process.env.CATCHUP_EXPORT_ARTIFACTS) {
    await page.locator('.de-scroll').evaluate(view => { view.scrollTop = view.scrollHeight })
    await page.locator('.de-scroll').screenshot({ path: process.env.CATCHUP_EXPORT_ARTIFACTS + '/editor.png' })
  }
  await click('← 내 문서')
  await page.getByText(letter.title, { exact: true }).click()
  await page.evaluate(() => Object.defineProperty(navigator, 'clipboard', {
    value: { writeText: async text => { window.copiedAnswer = text } },
  }))
  await click('답변 복사')
  await page.getByText('복사했습니다.').waitFor()
  assert.equal(await page.evaluate(() => window.copiedAnswer), answer)
})

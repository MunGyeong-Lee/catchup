const assert = require('node:assert/strict')
const { readFile } = require('node:fs/promises')
const { join } = require('node:path')
const { test } = require('node:test')
const { launchMockBrowser, mockBrowserUrl } = require('./browserGuard.cjs')

// Same 11pt, 7.8mm fixture as DocumentPageRendererTest. Load only the TTF files embedded by PDFBox.
test('bundled regular faces load offline and wrap mixed Korean text at the PDF page boundary', {
  skip: !mockBrowserUrl, timeout: 60000,
}, async t => {
  const browser = await launchMockBrowser()
  t.after(() => browser.close())
  const page = await browser.newPage()
  for (const [directory, family] of [
    ['noto-sans-kr', 'NotoSansKR'],
    ['nanum-myeongjo', 'NanumMyeongjo'],
    ['nanum-gothic-coding', 'NanumGothicCoding'],
  ]) {
    const path = join(__dirname, '../../back/src/main/resources/fonts', directory, family + '-Regular.ttf')
    const bytes = await readFile(path)
    const result = await page.evaluate(async ({ family, bytes }) => {
      const font = new FontFace(family, bytes, { weight: '400' })
      document.fonts.add(await font.load())
      await document.fonts.ready
      const block = document.createElement('div')
      block.style.cssText = `position:absolute;top:270.35mm;width:7.8mm;word-break:break-all;
        font:400 11pt/1.5 "${family}";font-synthesis:none;font-kerning:none;font-variant-ligatures:none`
      block.textContent = '한A1글B2'
      document.body.append(block)
      const range = document.createRange()
      range.selectNodeContents(block)
      const lines = Array.from(range.getClientRects(), rect => rect.width * 25.4 / 96)
      return { status: font.status, weight: getComputedStyle(block).fontWeight, lines,
        bottom: block.getBoundingClientRect().bottom * 25.4 / 96 }
    }, { family, bytes: new Uint8Array(bytes) })
    assert.equal(result.status, 'loaded')
    assert.equal(result.weight, '400')
    if (family === 'NanumGothicCoding') {
      assert.equal(result.lines.length, 2)
      assert.ok(result.lines.every(width => width > 7.7 && width <= 7.8))
      assert.ok(result.bottom <= 282 && result.bottom > 281.9)
    }
  }
})

const assert = require('node:assert/strict')
const { test } = require('node:test')
const { join } = require('node:path')
const { readdir, writeFile } = require('node:fs/promises')
const { launchMockBrowser, mockBrowserUrl } = require('./browserGuard.cjs')

test('visual page captures editor fonts, shapes, table, photo and bounded diagnostics offline', {
  skip: !mockBrowserUrl,
}, async t => {
  const browser = await launchMockBrowser()
  t.after(() => browser.close())
  const page = await browser.newPage()
  await page.route(mockBrowserUrl + '/', route => route.fulfill({ contentType: 'text/html', body: '<!doctype html><body></body>' }))
  await page.goto(mockBrowserUrl)
  const css = (await readdir(join(__dirname, '../dist/assets'))).find(name => name.endsWith('.css'))
  await page.addStyleTag({ url: '/assets/' + css })
  for (const file of ['freeformLayout', ...['renderVisualPage', 'visualAsset', 'editorReducer', 'editorFonts'].map(name => 'document/editor/' + name)]) {
    await page.route(mockBrowserUrl + '/' + file + '.js', route => route.fulfill({
      path: join(__dirname, '../src', file + '.js'), contentType: 'text/javascript',
    }))
  }
  const requests = []
  page.on('request', request => requests.push(request.url()))
  const result = await page.evaluate(async () => {
    const { renderVisualPage } = await import('/document/editor/renderVisualPage.js')
    const id = () => crypto.randomUUID()
    const pageId = id()
    const block = (type, x, y, width, height, props) => ({ type, x, y, width, height, blockId: id(), ...props })
    const photo = document.createElement('canvas')
    photo.width = photo.height = 80
    const brush = photo.getContext('2d')
    brush.fillStyle = '#fa7622'
    brush.fillRect(0, 0, 80, 80)
    const url = URL.createObjectURL(await new Promise(resolve => photo.toBlob(resolve)))
    const blocks = [
      block('SHAPE', 0, 0, 180, 32, { color: '#234578' }),
      block('TEXT', 5, 4, 120, 25, { text: '합성 문서 ABC\n두 번째 줄', fontFamily: 'serif', color: '#ffffff', fontSize: 20 }),
      block('IMAGE', 145, 3, 26, 26, { assetId: id() }),
      block('LINE', 0, 36, 180, 1, { color: '#234578' }),
      block('TABLE', 0, 44, 180, 26, { cells: [['이름', 'TEST'], ['항목', '123']] }),
      block('SHAPE', 0, 80, 10, 10, { round: true, color: '#226644' }),
      block('TEXT', 15, 80, 40, 13, { text: '한글 ABC 123 한글 ABC 123', fontFamily: 'monospace' }),
    ]
    const content = { pages: [{ pageId, blocks }] }
    const render = (resolve = () => url, signal) => renderVisualPage(content, { pageId }, resolve, signal)
    const output = await render()
    const bitmap = await createImageBitmap(await (await fetch(output.pageImage)).blob())
    const dimensions = [bitmap.width, bitmap.height]
    photo.width = bitmap.width
    photo.height = bitmap.height
    brush.drawImage(bitmap, 0, 0)
    bitmap.close()
    const pixel = (x, y) => [...brush.getImageData(Math.round(x * 1280 / 297), Math.round(y * 1280 / 297), 1, 1).data]
    const colors = [pixel(16, 16), pixel(170, 25), pixel(20, 100), pixel(20, 51.5)]
    const before = document.body.childElementCount
    const errors = []
    for (const invalid of ['https://invalid.example/photo', '/api/private', url + '?x']) {
      try { await render(() => invalid) } catch (error) { errors.push(error.message) }
    }
    const controller = new AbortController()
    try { await render(() => { controller.abort(); return url }, controller.signal) } catch (error) { errors.push(error.name) }
    URL.revokeObjectURL(url)
    blocks.splice(0, blocks.length, ...Array.from({ length: 8 }, () =>
      block('TEXT', -1, 0, 20, 2, { text: 'SECRET\nSECRET' })))
    content.pages[0].orientation = 'LANDSCAPE'
    const { diagnostics } = await render()
    return { output, diagnostics, dimensions, colors, errors, cleaned: before === document.body.childElementCount }
  })
  const jpeg = Buffer.from(result.output.pageImage.split(',')[1], 'base64')
  if (process.env.VISUAL_CAPTURE) await writeFile(process.env.VISUAL_CAPTURE, jpeg)
  assert.ok(jpeg.length <= 512 * 1024)
  assert.deepEqual(result.dimensions, [905, 1280])
  assert.deepEqual(result.output.diagnostics, [])
  assert.deepEqual(result.errors, [...Array(3).fill('Invalid asset URL'), 'AbortError'])
  assert.equal(result.cleaned, true)
  assert.equal(result.diagnostics.length, 20)
  for (const kind of ['clip', 'margin', 'overlap']) assert.ok(result.diagnostics.some(item => item.startsWith(kind)))
  assert.ok(result.diagnostics.every(item => item.length <= 160 && !item.includes('SECRET')))
  assert.ok(requests.every(url => url.startsWith(mockBrowserUrl + '/') || url.startsWith('blob:') || url.startsWith('data:')))
  for (const [index, rgb] of [[35, 69, 120], [250, 118, 34], [34, 102, 68], [35, 69, 120]].entries()) {
    assert.ok(rgb.every((channel, i) => Math.abs(result.colors[index][i] - channel) < 15))
  }
})

test('document image limits include 20 MiB and 16 million pixels and reject excess before decoding', async () => {
  const { drawAsset } = await import('../src/document/editor/visualAsset.js')
  const assetId = '12345678-1234-1234-1234-123456789abc'
  const maxBytes = 20 * 1024 * 1024
  const originalGlobals = Object.getOwnPropertyDescriptors(globalThis)
  let decodeCount = 0
  let drawCount = 0
  async function drawSyntheticPng(byteCount, width, height) {
    const header = new DataView(new ArrayBuffer(24))
    header.setUint32(0, 0x89504e47)
    header.setUint32(4, 0x0d0a1a0a)
    header.setUint32(16, width)
    header.setUint32(20, height)
    globalThis.fetch = async () => new Response(new Blob([header, new Uint8Array(byteCount - 24)]))
    return drawAsset({ drawImage() { drawCount++ } }, { assetId },
      () => '/api/documents/1/assets/' + assetId, new AbortController().signal, 100, 100)
  }
  try {
    globalThis.location = { origin: 'https://mock.invalid' }
    globalThis.createImageBitmap = async () => {
      decodeCount++
      return { width: 4000, height: 4000, close() {} }
    }
    await drawSyntheticPng(maxBytes, 4000, 4000)
    await assert.rejects(drawSyntheticPng(maxBytes + 1, 1, 1), /Image too large/)
    await assert.rejects(drawSyntheticPng(24, 1, 16_000_001), /Invalid image size/)
    assert.equal(decodeCount, 1)
    assert.equal(drawCount, 1)
  } finally {
    for (const name of ['location', 'fetch', 'createImageBitmap']) {
      if (originalGlobals[name]) Object.defineProperty(globalThis, name, originalGlobals[name])
      else delete globalThis[name]
    }
  }
})

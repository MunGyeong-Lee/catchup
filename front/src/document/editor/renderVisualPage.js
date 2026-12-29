import { pageLayout, validCells } from './editorReducer.js'
import { documentFontFamily, loadDocumentFonts } from './editorFonts.js'
import { drawAsset, uuid } from './visualAsset.js'

const pixelsPerMm = 96 / 25.4
const roundMm = value => Math.round(value * 100) / 100
const mm = pixels => roundMm(pixels / pixelsPerMm)

function checkPage(page) {
  if (!page || !uuid.test(page.pageId) || !Array.isArray(page.blocks) || page.blocks.length > 500) {
    throw new Error('Invalid visual page')
  }
  const layout = pageLayout(page)
  if (!(layout.innerWidth > 0 && layout.innerHeight > 0)
    || Object.values(layout.margins).some(value => !Number.isFinite(value) || value < 0)) throw new Error('Invalid margins')
  let characters = 0
  let cells = 0
  let images = 0
  for (const block of page.blocks) {
    const { x, y, width, height, fontSize = 11, type } = block
    if (!uuid.test(block.blockId) || ![x, y, width, height, fontSize].every(value => Number.isFinite(value) && Math.abs(value) <= 1000)
      || width <= 0 || height <= 0 || fontSize <= 0) throw new Error('Invalid visual block')
    if (type === 'TABLE') {
      cells += block.cells.length * (block.cells[0]?.length ?? 0)
      if (cells > 2000 || !validCells(block.cells)) throw new Error('Invalid table')
      for (const row of block.cells) for (const cell of row) characters += cell.length
    } else if (type === 'TEXT') {
      if (typeof (block.text ?? '') !== 'string') throw new Error('Invalid text')
      characters += block.text?.length ?? 0
    } else if (type === 'IMAGE') images++
    else if (!['SHAPE', 'LINE'].includes(type)) throw new Error('Unknown block')
    if (characters > 100000 || images > 30) throw new Error('Visual page too large')
  }
  return layout
}

// Range reflects Chrome's break-spaces and break-all rules, including explicit newlines.
function drawText(context, probe, text, width, height, report) {
  if (!text) return
  probe.style.width = width + 'px'
  probe.textContent = text + (text.endsWith('\n') ? '\u200b' : '')
  const bounds = probe.getBoundingClientRect()
  const overflowX = Math.max(0, probe.scrollWidth - Math.ceil(width))
  if (bounds.height > height + 0.1 || overflowX) report(mm(overflowX), mm(Math.max(0, bounds.height - height)))
  const range = document.createRange()
  const node = probe.firstChild
  const ascent = context.measureText('한A').fontBoundingBoxAscent
  let start = 0
  let line
  function paint(end) {
    if (line) context.fillText(text.slice(start, end), line.left - bounds.left, line.top - bounds.top + ascent)
  }
  for (let index = 0; index < text.length; index++) {
    range.setStart(node, index)
    range.setEnd(node, index + 1)
    const rect = range.getBoundingClientRect()
    if (text[index] === '\n' || !line || rect.top !== line.top) {
      paint(index)
      if (rect.top - bounds.top >= height) return
      line = text[index] === '\n' ? null : rect
      start = index
    }
  }
  paint(text.length)
}

function clip(context, width, height) {
  context.beginPath()
  context.rect(0, 0, width, height)
  context.clip()
}

function drawTable(context, probe, rows, width, height, report) {
  const cellWidth = (width - 1) / rows[0].length
  const cellHeight = (height - 1) / rows.length
  if (cellWidth <= 5 || cellHeight <= 5) report('cellSize', mm(cellWidth), mm(cellHeight))
  rows.forEach((row, r) => row.forEach((text, c) => {
    context.save()
    context.translate(0.5 + c * cellWidth, 0.5 + r * cellHeight)
    context.strokeRect(0, 0, cellWidth, cellHeight)
    if (cellWidth > 5 && cellHeight > 5) {
      context.translate(2.5, 2.5)
      clip(context, cellWidth - 5, cellHeight - 5)
      drawText(context, probe, text, cellWidth - 5, cellHeight - 5, (x, y) => report('cellClip', r, c, x, y))
    }
    context.restore()
  }))
}

function encode(canvas, signal) {
  for (const quality of [0.92, 0.8, 0.65, 0.45, 0.25, 0.12]) {
    signal.throwIfAborted()
    const image = canvas.toDataURL('image/jpeg', quality)
    if (image.startsWith('data:image/jpeg;base64,') && (image.length - 23) * 3 / 4 <= 512 * 1024) return image
  }
  throw new Error('JPEG unavailable or too large')
}

export async function renderVisualPage(content, selection, resolveAssetUrl, signal = new AbortController().signal) {
  signal.throwIfAborted()
  const page = content.pages.find(item => item.pageId === selection.pageId)
  const layout = checkPage(page)
  if (selection.blockId && !page.blocks.some(block => block.blockId === selection.blockId)) {
    throw new Error('Unknown visual selection')
  }
  let cancelFonts
  const aborted = new Promise((_, reject) => {
    cancelFonts = () => reject(signal.reason)
    signal.addEventListener('abort', cancelFonts, { once: true })
  })
  try {
    await Promise.race([loadDocumentFonts(document.fonts), aborted])
  } finally {
    signal.removeEventListener('abort', cancelFonts)
  }
  signal.throwIfAborted()
  const canvas = document.createElement('canvas')
  canvas.width = Math.round(1280 * layout.width / 297)
  canvas.height = Math.round(1280 * layout.height / 297)
  const probe = document.createElement('div')
  probe.style.cssText = 'position:fixed;left:0;top:0;visibility:hidden;pointer-events:none;white-space:break-spaces;word-break:break-all;font-kerning:none;font-variant-ligatures:none;font-synthesis:none'
  document.body.append(probe)
  try {
    const context = canvas.getContext('2d')
    context.fillStyle = 'white'
    context.fillRect(0, 0, canvas.width, canvas.height)
    context.scale(canvas.width / layout.width / pixelsPerMm, canvas.height / layout.height / pixelsPerMm)
    context.translate(layout.margins.left * pixelsPerMm, layout.margins.top * pixelsPerMm)
    const diagnostics = []
    const foreground = []
    for (const block of page.blocks) {
      signal.throwIfAborted()
      const { type, x, y, blockId, fontSize = 11 } = block
      const report = (kind, ...values) => {
        if (diagnostics.length < 20) diagnostics.push([kind, blockId, ...values].join(' '))
      }
      const right = x + block.width
      const bottom = y + block.height
      if (x < 0 || y < 0 || right > layout.innerWidth + 0.001 || bottom > layout.innerHeight + 0.001) {
        report('margin', roundMm(x), roundMm(y), roundMm(layout.innerWidth - right), roundMm(layout.innerHeight - bottom))
      }
      if (['TEXT', 'TABLE', 'IMAGE'].includes(type)) {
        for (const other of foreground) {
          const dx = Math.min(right, other.right) - Math.max(x, other.x)
          const dy = Math.min(bottom, other.bottom) - Math.max(y, other.y)
          if (dx > 0.1 && dy > 0.1) report('overlap', other.blockId, roundMm(dx), roundMm(dy))
        }
        foreground.push({ blockId, x, y, right, bottom })
      }
      const width = block.width * pixelsPerMm
      const height = block.height * pixelsPerMm
      context.save()
      context.translate(x * pixelsPerMm, y * pixelsPerMm)
      clip(context, width, height)
      context.fillStyle = context.strokeStyle = /^#[a-f0-9]{6}$/i.test(block.color) ? block.color : '#252935'
      const font = fontSize + 'pt ' + documentFontFamily(block.fontFamily)
      context.font = font
      context.fontKerning = 'none'
      probe.style.font = font
      probe.style.lineHeight = '1.5'
      if (type === 'TEXT') drawText(context, probe, block.text, width, height, (dx, dy) => report('clip', dx, dy))
      else if (type === 'TABLE') drawTable(context, probe, block.cells, width, height, report)
      else if (type === 'IMAGE') {
        if (block.assetId) await drawAsset(context, block, resolveAssetUrl, signal, width, height)
        else report('emptyImage')
      } else if (type === 'SHAPE' && block.round) {
        context.beginPath()
        context.ellipse(width / 2, height / 2, width / 2, height / 2, 0, 0, Math.PI * 2)
        context.fill()
      } else context.fillRect(0, 0, width, height)
      context.restore()
    }
    return { pageId: page.pageId, pageImage: encode(canvas, signal), diagnostics }
  } finally {
    probe.remove()
    canvas.width = canvas.height = 0
  }
}

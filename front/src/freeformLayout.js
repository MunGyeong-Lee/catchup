const sides = ['top', 'right', 'bottom', 'left']
export const allSides = value => Object.fromEntries(sides.map(side => [side, value]))
export const mm = value => Math.round(value * 1000) / 1000
export const clamp = (value, min, max) => Math.min(max, Math.max(min, value))

/** All coordinates in the editor are millimetres from the inside of the page margins. */
export function getPageLayout(page) {
  const [width, height] = page.orientation === 'LANDSCAPE' ? [297, 210] : [210, 297]
  const margins = page.design ? { ...allSides(15), ...page.design.margins } : allSides(20)
  return { width, height, margins,
    innerWidth: mm(width - margins.left - margins.right),
    innerHeight: mm(height - margins.top - margins.bottom) }
}

export function createFreeformPage(id, commonStyle = {}) {
  return { id, orientation: 'PORTRAIT', blocks: [], design: {
    margins: allSides(15), background: { color: '#ffffff', opacity: 1 }, commonStyle, blocks: {},
  } }
}

export function newBlockDesign(type, bounds, zIndex) {
  return { ...bounds, zIndex, mode: 'MANUAL', content: [],
    style: { padding: allSides(type === 'TEXT' ? 2 : 0) } }
}

/** Project the entire legacy grid, including unused cells and merged rows, onto A4. */
export function convertGridPage(page) {
  if (page.design) return page
  const { innerWidth, innerHeight, margins } = getPageLayout(page)
  const rows = Math.max(16, ...page.blocks.map(({ placement }) => placement.row + (placement.rowSpan ?? 1) - 1))
  const blocks = {}
  for (const [index, { id, type, placement }] of page.blocks.entries()) {
    const { column, row, columnSpan, rowSpan = 1 } = placement
    const x = mm(innerWidth * (column - 1) / 12)
    const y = mm(innerHeight * (row - 1) / rows)
    blocks[id] = newBlockDesign(type, {
      x, y,
      width: mm(innerWidth * (column - 1 + columnSpan) / 12 - x),
      height: mm(innerHeight * (row - 1 + rowSpan) / rows - y),
    }, index)
  }
  return { ...page, design: { ...createFreeformPage(page.id).design, margins, blocks } }
}

export function patchDesign(page, changes) {
  return { ...page, design: { ...page.design, ...changes } }
}

export function updateBlocks(page, ids, changes) {
  const blocks = { ...page.design.blocks }
  for (const id of ids) {
    const previous = blocks[id]
    blocks[id] = { ...previous, ...(typeof changes === 'function' ? changes(previous, id) : changes) }
  }
  return patchDesign(page, { blocks })
}

/** Keep positions and sizes in mm where possible, fitting only the edges that no longer fit. */
export function resizePage(page, orientation, margins) {
  const next = patchDesign({ ...page, orientation }, { margins })
  const { innerWidth, innerHeight } = getPageLayout(next)
  if (innerWidth < 10 || innerHeight < 10) return page
  return updateBlocks(next, page.blocks.map(block => block.id), block => {
    const width = Math.min(innerWidth, block.width)
    const height = Math.min(innerHeight, block.height)
    return { width, height, x: mm(Math.min(block.x, innerWidth - width)), y: mm(Math.min(block.y, innerHeight - height)) }
  })
}

export function selectedBounds(page, ids) {
  const selected = ids.map(id => page.design.blocks[id])
  const x = Math.min(...selected.map(item => item.x))
  const y = Math.min(...selected.map(item => item.y))
  return { x, y,
    width: mm(Math.max(...selected.map(item => item.x + item.width)) - x),
    height: mm(Math.max(...selected.map(item => item.y + item.height)) - y) }
}

export function dragBounds(bounds, handle, dx, dy, layout) {
  const { x, y, width, height } = bounds
  const { innerWidth, innerHeight } = layout
  if (handle === 'move') return { ...bounds, x: clamp(x + dx, 0, innerWidth - width), y: clamp(y + dy, 0, innerHeight - height) }
  const left = handle.includes('w') ? clamp(x + dx, 0, x + width - 2) : x
  const top = handle.includes('n') ? clamp(y + dy, 0, y + height - 2) : y
  const right = handle.includes('e') ? clamp(x + width + dx, x + 2, innerWidth) : x + width
  const bottom = handle.includes('s') ? clamp(y + height + dy, y + 2, innerHeight) : y + height
  return { x: left, y: top, width: right - left, height: bottom - top }
}

/** All selected blocks share a transform so grouping never flattens their inner components. */
export function transformBlocks(page, ids, requested) {
  const { innerWidth, innerHeight } = getPageLayout(page)
  const original = selectedBounds(page, ids)
  const width = clamp(requested.width, 2, innerWidth)
  const height = clamp(requested.height, 2, innerHeight)
  const x = clamp(requested.x, 0, innerWidth - width)
  const y = clamp(requested.y, 0, innerHeight - height)
  const scaleX = width / original.width
  const scaleY = height / original.height
  return updateBlocks(page, ids, block => {
    const left = mm(x + (block.x - original.x) * scaleX)
    const top = mm(y + (block.y - original.y) * scaleY)
    return { x: left, y: top,
      width: mm(x + (block.x + block.width - original.x) * scaleX - left),
      height: mm(y + (block.y + block.height - original.y) * scaleY - top) }
  })
}

export function reorderLayers(page, ids, action) {
  const layers = page.blocks.map(block => block.id).sort((a, b) => page.design.blocks[a].zIndex - page.design.blocks[b].zIndex)
  const reverse = action === 'back' || action === 'lower'
  if (reverse) layers.reverse()
  if (action === 'front' || action === 'back') {
    layers.sort((a, b) => Number(ids.includes(a)) - Number(ids.includes(b)))
  } else {
    for (let i = layers.length - 2; i >= 0; i--) {
      if (ids.includes(layers[i]) && !ids.includes(layers[i + 1])) {
        const old = layers[i]
        layers[i] = layers[i + 1]
        layers[i + 1] = old
      }
    }
  }
  if (reverse) layers.reverse()
  return updateBlocks(page, layers, (_, id) => ({ zIndex: layers.indexOf(id) }))
}

export function alignBlocks(page, ids, axis, mode) {
  const size = axis === 'x' ? 'width' : 'height'
  const bounds = selectedBounds(page, ids)
  if (mode === 'distribute') {
    const blocks = page.design.blocks
    const sorted = [...ids].sort((a, b) => blocks[a][axis] - blocks[b][axis])
    const gap = (bounds[size] - ids.reduce((sum, id) => sum + blocks[id][size], 0)) / (ids.length - 1)
    let start = bounds[axis]
    return updateBlocks(page, sorted, block => {
      const position = mm(start)
      start += block[size] + gap
      return { [axis]: position }
    })
  }
  const ratio = { start: 0, center: 0.5, end: 1 }[mode]
  return updateBlocks(page, ids, block => ({ [axis]: mm(bounds[axis] + (bounds[size] - block[size]) * ratio) }))
}

export function removeBlocks(page, ids) {
  const blocks = page.blocks.filter(block => !ids.includes(block.id))
  if (!page.design) return { ...page, blocks }
  const next = { ...page.design.blocks }
  for (const id of ids) delete next[id]
  return patchDesign({ ...page, blocks }, { blocks: next })
}

export function copyBlocks(page, ids) {
  return structuredClone(page.blocks.filter(block => ids.includes(block.id))
    .map(block => ({ block, design: page.design.blocks[block.id] }))
    .sort((a, b) => a.design.zIndex - b.design.zIndex))
}

export function pasteBlocks(page, snapshot, createId) {
  const design = { ...page.design.blocks }
  const blocks = [...page.blocks]
  const ids = []
  const groups = new Map()
  let layer = Math.max(-1, ...Object.values(design).map(block => block.zIndex))
  for (const item of structuredClone(snapshot)) {
    const id = createId()
    ids.push(id)
    const block = item.design
    if (block.groupId) {
      if (!groups.has(block.groupId)) groups.set(block.groupId, crypto.randomUUID())
      block.groupId = groups.get(block.groupId)
    }
    design[id] = { ...block, zIndex: ++layer }
    blocks.push({ ...item.block, id })
  }
  const next = patchDesign({ ...page, blocks }, { blocks: design })
  const bounds = selectedBounds(next, ids)
  return { page: transformBlocks(next, ids, { ...bounds, x: bounds.x + 5, y: bounds.y + 5 }), ids }
}

export function hasContent(block) {
  return Boolean(block?.photo?.src && !block.photo.removed) || (block?.content ?? []).some(item => item.type !== 'TEXT' || item.text?.trim() || item.runs?.some(run => run.text?.trim()))
}

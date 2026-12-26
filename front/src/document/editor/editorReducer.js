import { getPageLayout, mm } from '../../freeformLayout.js'

export function pageLayout(page) {
  return getPageLayout({ orientation: page.orientation, design: { margins: page.margins } })
}

export function createEditorState(content) {
  return { content, past: [], future: [] }
}

export function validCells(cells) {
  if (!Array.isArray(cells) || !Array.isArray(cells[0]) || !cells[0].length) return false
  for (const row of cells) {
    if (!Array.isArray(row) || row.length !== cells[0].length) return false
    for (const cell of row) if (typeof cell !== 'string') return false
  }
  return true
}

export function validBlock(page, { x, y, width, height, type, cells }) {
  if (type === 'TABLE' && !validCells(cells)) return false
  const { innerWidth, innerHeight } = pageLayout(page)
  return [x, y, width, height].every(Number.isFinite)
    && x >= 0 && y >= 0 && width > 0 && height > 0
    && mm(x + width) <= innerWidth && mm(y + height) <= innerHeight
}

function insert(items, item, index = items.length) {
  if (Number.isInteger(index) && index >= 0 && index <= items.length) {
    return items.toSpliced(index, 0, item)
  }
}

function move(items, from, to) {
  if (from !== to && Number.isInteger(to)) return insert(items.toSpliced(from, 1), items[from], to)
}

function editPages(pages, command) {
  const { type, pageId, blockId, index, changes } = command
  const blockExists = id => pages.some(page => page.blocks.some(block => block.blockId === id))
  if (type === 'ADD_PAGE') {
    const page = command.page
    if (!page?.pageId || pages.some(item => item.pageId === page.pageId) || !Array.isArray(page.blocks)) return
    const ids = page.blocks.map(block => block.blockId)
    if (new Set(ids).size !== ids.length || ids.some(id => !id || blockExists(id))) return
    if (page.blocks.every(block => validBlock(page, block))) return insert(pages, page, index)
    return
  }

  const pageIndex = pages.findIndex(page => page.pageId === pageId)
  if (pageIndex < 0) return
  if (type === 'DELETE_PAGE') return pages.length > 1 ? pages.toSpliced(pageIndex, 1) : undefined
  if (type === 'MOVE_PAGE') return move(pages, pageIndex, index)

  const page = pages[pageIndex]
  const { blocks } = page
  const blockIndex = blocks.findIndex(block => block.blockId === blockId)
  let nextBlocks
  if (type === 'ADD_BLOCK') {
    const block = command.block
    if (!block?.blockId || blockExists(block.blockId) || !validBlock(page, block)) return
    nextBlocks = insert(blocks, block, index)
  } else if (blockIndex >= 0) {
    const block = blocks[blockIndex]
    if (type === 'DELETE_BLOCK') nextBlocks = blocks.toSpliced(blockIndex, 1)
    if (type === 'MOVE_BLOCK') nextBlocks = move(blocks, blockIndex, index)
    if (type === 'UPDATE_BLOCK' && changes) {
      if ('blockId' in changes || 'type' in changes) return
      if (Object.keys(changes).every(key => Object.is(block[key], changes[key]))) return
      const updated = { ...block, ...changes }
      if (validBlock(page, updated)) nextBlocks = blocks.with(blockIndex, updated)
    }
  }
  if (nextBlocks) return pages.with(pageIndex, { ...page, blocks: nextBlocks })
}

// Immutable page and block arrays share unchanged objects. Restoring the previous
// content also removes optional properties introduced by the forward operation.
function applyCommand(state, command) {
  const { content, past, future } = state
  if (command.type === 'UNDO') {
    return past.length ? { content: past.at(-1), past: past.slice(0, -1), future: [...future, content] } : state
  }
  if (command.type === 'REDO') {
    return future.length ? { content: future.at(-1), past: [...past, content], future: future.slice(0, -1) } : state
  }
  const pages = editPages(content.pages, command)
  if (!pages) return state
  return { content: { ...content, pages }, past: [...past.slice(-99), content], future: [] }
}

// A history entry shares unchanged objects with the current document. Check both
// directions so redo cannot reinsert a locked target that is currently absent.
function preservesTargets(before, after, lockedIds) {
  return before.every((page, index) => {
    const next = after.find(item => item.pageId === page.pageId)
    if (lockedIds.includes(page.pageId)) return page === next && (before.length !== after.length || after[index] === page)
    if (page === next) return true
    return page.blocks.every((block, position) => {
      if (!lockedIds.includes(block.blockId)) return true
      if (!next) return false
      return page.blocks.length === next.blocks.length
        ? next.blocks[position] === block
        : next.blocks.includes(block)
    })
  })
}

export function editorReducer(state, command, lockedIds = []) {
  const next = applyCommand(state, command)
  if (next === state || !Array.isArray(lockedIds) || !lockedIds.length) return next
  const before = state.content.pages
  const after = next.content.pages
  if (!preservesTargets(before, after, lockedIds) || !preservesTargets(after, before, lockedIds)) return state
  return next
}

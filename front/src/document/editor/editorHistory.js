import { createEditorState, validBlock } from './editorReducer.js'

function equalValue(left, right) {
  return left === right || JSON.stringify(left) === JSON.stringify(right)
}

// Each adjacent snapshot differs by exactly one local command. Apply that
// difference to the incoming document, retaining external values on conflicts.
function replayList(before, after, current, id, update) {
  const byId = items => new Map(items.map(item => [item[id], item]))
  const previous = byId(before)
  const desired = byId(after)
  const live = byId(current)
  const removed = before.find(item => !desired.has(item[id]))
  if (removed) {
    if (!equalValue(removed, live.get(removed[id]))) return current
    return current.filter(item => item[id] !== removed[id])
  }
  const added = after.find(item => !previous.has(item[id]))
  if (added) {
    if (live.has(added[id])) return current
    const following = after.slice(after.indexOf(added) + 1).find(item => live.has(item[id]))
    return current.toSpliced(following ? current.indexOf(live.get(following[id])) : current.length, 0, added)
  }
  if (before.some((item, index) => item[id] !== after[index][id])) {
    // A conflicting external reorder takes precedence over the local move.
    if (before.length !== current.length || before.some((item, index) => item[id] !== current[index][id])) return current
    return after.map(item => live.get(item[id]))
  }
  const changed = before.find(item => item !== desired.get(item[id]))
  if (!changed || !live.has(changed[id])) return current
  const target = live.get(changed[id])
  const result = update(changed, desired.get(changed[id]), target)
  return result === target ? current : current.with(current.indexOf(target), result)
}

function replayStep(before, after, current, conflicts) {
  const pages = replayList(before.pages, after.pages, current.pages, 'pageId', (from, to, page) => {
    const blocks = replayList(from.blocks, to.blocks, page.blocks, 'blockId', (oldBlock, newBlock, block) => {
      if (block.type !== oldBlock.type) return block
      const updated = { ...block }
      let changed = false
      for (const key of new Set([...Object.keys(oldBlock), ...Object.keys(newBlock)])) {
        if (equalValue(oldBlock[key], newBlock[key])) continue
        const field = block.blockId + '/' + key
        if (!equalValue(oldBlock[key], block[key])) conflicts.add(field)
        if (conflicts.has(field)) continue
        if (key in newBlock) updated[key] = newBlock[key]
        else delete updated[key]
        changed = true
      }
      return changed && validBlock(page, updated) ? updated : block
    })
    return blocks === page.blocks ? page : { ...page, blocks }
  })
  return pages === current.pages || !pages.length ? current : { ...current, pages }
}

export function reconcileEditorState(state, content) {
  const pageIds = new Set(content.pages.map(page => page.pageId))
  if (!state.content.pages.some(page => pageIds.has(page.pageId))) return createEditorState(content)

  function replay(history) {
    const conflicts = new Set()
    const snapshots = []
    let before = state.content
    let current = content
    for (const after of history.toReversed()) {
      const next = replayStep(before, after, current, conflicts)
      if (next !== current) snapshots.push(next)
      before = after
      current = next
    }
    return snapshots.reverse()
  }
  return { content, past: replay(state.past), future: replay(state.future) }
}

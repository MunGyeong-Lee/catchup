import { applyOperation, selectedItem, validateSelection } from './commands.js'

const same = (left, right) => left === right || JSON.stringify(left) === JSON.stringify(right)
const pageIndex = (content, selection) => content.pages.findIndex(page => page.pageId === selection.pageId)

// Restore only the locked target in the latest content, including removed optional fields.
function restore(content, { selection, before, originalIndex }) {
  if (!selection) return content
  const { questionId, blockId } = selection
  if (questionId) {
    const questions = content.questions.map(item => item.questionId === questionId ? before : item)
    return { ...content, questions }
  }
  const index = pageIndex(content, selection)
  const page = content.pages[index]
  if (blockId) {
    const blocks = page.blocks.map(item => item.blockId === blockId ? before : item)
    return { ...content, pages: content.pages.with(index, { ...page, blocks }) }
  }
  const pages = content.pages.toSpliced(index, 1)
  pages.splice(originalIndex ?? index, 0, before)
  return { ...content, pages }
}

/**
 * One instance per workspace. Pass immutable content. Feed SSE events in wire order. Application and rollback are
 * synchronous so completed cannot overtake a pending edit or expose partial drafts.
 */
export function createDocumentOperations({ sessionId, content }) {
  let active
  const history = []
  const requests = new Set()

  function canUndo() {
    const entry = history.at(-1)
    return !active && Boolean(entry) && same(selectedItem(content, entry.selection), entry.after)
  }

  function snapshot() {
    const selection = active?.selection
    const lockedId = selection?.questionId ?? selection?.blockId ?? selection?.pageId
    return {
      content, draftContent: active ? restore(content, active) : content,
      saveBlocked: Boolean(active), lockedSelection: selection ?? null,
      lockedIds: lockedId ? [lockedId] : [],
      canUndo: canUndo(),
    }
  }

  function start(requestId, selection = null) {
    if (active || !requestId || requests.has(requestId)) throw new Error('중복된 편집 요청입니다.')
    if (selection !== null) validateSelection(content, selection)
    requests.add(requestId)
    active = { requestId, selection: selection && Object.freeze({ ...selection }),
      before: selection && selectedItem(content, selection), phase: 'waiting' }
    return { sessionId, requestId, selection: active.selection, content }
  }

  // Keep the original rollback target and lock until both streams have finished.
  function beginReview(ids, requestId) {
    if (!matches(ids) || !active.changed || active.review || !requestId || requests.has(requestId)) {
      throw new Error('잘못된 편집 검토 요청입니다.')
    }
    requests.add(requestId)
    active = { ...active, requestId, review: true, phase: 'waiting' }
    return { sessionId, requestId, selection: active.selection, content }
  }

  function matches(data) {
    return active && data?.sessionId === sessionId && data.requestId === active.requestId
  }

  function stop(data) {
    if (!matches(data)) return false
    content = restore(content, active)
    active = undefined
    return true
  }

  function receive(event, data) {
    if (!matches(data)) return false
    try {
      if (event === 'error') return stop(data)
      if (event === 'started' && active.phase === 'waiting') active.phase = 'started'
      else if (active.phase === 'waiting') throw new Error('대화 시작 이벤트가 없습니다.')
      else if (event === 'edit_started' && active.phase === 'started') active.phase = 'editing'
      else if (event === 'document_operation' && active.phase === 'editing') {
        const { operation } = data
        if (operation?.type === 'MOVE_PAGE') active.originalIndex ??= pageIndex(content, active.selection)
        content = applyOperation(content, active.selection, operation)
        active.changed = true
      } else if (event === 'completed') {
        if (active.changed) {
          history.push({ ...active, after: selectedItem(content, active.selection) })
        }
        active = undefined
      } else if (!['message_delta', 'question'].includes(event)) {
        throw new Error('잘못된 대화 이벤트입니다.')
      }
      return true
    } catch (error) {
      stop(data)
      throw error
    }
  }

  function edit(nextContent) {
    const selection = active?.selection
    if (selection && !same(selectedItem(content, selection), selectedItem(nextContent, selection))) return false
    content = nextContent
    return true
  }

  function undo() {
    if (!canUndo()) return false
    content = restore(content, history.pop())
    return true
  }

  function switchSession(nextSessionId, nextContent) {
    if (nextSessionId === sessionId) throw new Error('새 세션 식별자가 필요합니다.')
    active = undefined
    history.length = 0
    requests.clear()
    sessionId = nextSessionId
    content = nextContent
  }

  return { snapshot, start, beginReview, receive, stop, edit, undo, switchSession }
}

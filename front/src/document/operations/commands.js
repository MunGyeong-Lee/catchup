import { editorReducer } from '../editor/editorReducer.js'
import { applyAnswerChanges } from '../questions/questions.js'

const uuid = /^[\da-f]{8}-(?:[\da-f]{4}-){3}[\da-f]{12}$/i
const geometry = ['x', 'y', 'width', 'height']
const fields = new Map([
  ['TEXT', ['text', 'color', 'fontSize', 'fontFamily']],
  ['TABLE', ['cells', 'color', 'fontSize', 'fontFamily']],
  ['IMAGE', []],
  ['SHAPE', ['color', 'round']],
  ['LINE', ['color']],
])

function check(condition) {
  if (!condition) throw new Error('허용되지 않은 문서 편집 명령입니다.')
}

function only(object, keys) {
  check(object && typeof object === 'object' && !Array.isArray(object)
    && Object.keys(object).every(key => keys.includes(key)))
}

export function selectedItem(content, selection) {
  const { pageId, blockId, questionId } = selection
  if (questionId) return content.questions?.find(item => item.questionId === questionId)
  const page = content.pages?.find(item => item.pageId === pageId)
  return blockId ? page?.blocks.find(item => item.blockId === blockId) : page
}

export function validateSelection(content, selection) {
  only(selection, content.questions ? ['questionId'] : ['pageId', 'blockId'])
  check(Object.entries(selection).every(([key, id]) =>
    (key === 'blockId' && id === null) || (typeof id === 'string' && uuid.test(id)))
    && selectedItem(content, selection))
}

function validateChanges(type, changes) {
  check(fields.has(type))
  only(changes, [...geometry, ...fields.get(type)])
  check(Object.keys(changes).length > 0)
  for (const [key, value] of Object.entries(changes)) {
    if (geometry.includes(key)) check(Number.isFinite(value))
    if (key === 'text') check(typeof value === 'string')
    if (key === 'round') check(typeof value === 'boolean')
    if (key === 'color') check(typeof value === 'string' && /^#[\da-f]{6}$/i.test(value))
    if (key === 'fontSize') check(Number.isFinite(value) && value > 0)
    if (key === 'fontFamily') check(['Noto Sans KR', 'serif', 'sans-serif', 'monospace'].includes(value))
    if (key === 'cells') check(Array.isArray(value) && value.length && value.every(row =>
      Array.isArray(row) && row.length && row.length === value[0].length
      && row.every(cell => typeof cell === 'string')))
  }
}

// #250 owns page bounds, duplicate IDs and indices. #253 owns answer limits and image rejection.
export function applyOperation(content, selection, operation) {
  check(selection && operation)
  const { type, pageId, blockId, block, changes, questionId, answer } = operation
  if (selection.questionId) {
    only(operation, ['type', 'questionId', 'answer'])
    check(type === 'UPDATE_ANSWER' && questionId === selection.questionId && typeof answer === 'string')
    const questions = content.questions.map(item => item.questionId === questionId ? { ...item, answer } : item)
    return applyAnswerChanges(content, { ...content, questions })
  }

  check(pageId === selection.pageId)
  if (selection.blockId) check(type === 'UPDATE_BLOCK' && blockId === selection.blockId)
  if (type === 'MOVE_BLOCK' || type === 'MOVE_PAGE') check(Number.isInteger(operation.index))
  if (type === 'DELETE_BLOCK' || type === 'MOVE_BLOCK') check(typeof blockId === 'string' && uuid.test(blockId))
  switch (type) {
    case 'UPDATE_BLOCK': {
      only(operation, ['type', 'pageId', 'blockId', 'changes'])
      check(typeof blockId === 'string' && uuid.test(blockId))
      const target = selectedItem(content, { pageId, blockId })
      validateChanges(target?.type, changes)
      break
    }
    case 'ADD_BLOCK': {
      only(operation, ['type', 'pageId', 'block', 'index'])
      const { type: blockType, blockId: id, ...values } = block
      check(['TEXT', 'SHAPE', 'LINE', 'TABLE'].includes(blockType) && typeof id === 'string' && uuid.test(id))
      validateChanges(blockType, values)
      break
    }
    case 'DELETE_BLOCK':
      only(operation, ['type', 'pageId', 'blockId'])
      check(selectedItem(content, { pageId, blockId })?.type !== 'IMAGE')
      break
    case 'MOVE_BLOCK':
      only(operation, ['type', 'pageId', 'blockId', 'index'])
      break
    case 'MOVE_PAGE':
      only(operation, ['type', 'pageId', 'index'])
      break
    default:
      check(false)
  }
  const state = { content, past: [], future: [] }
  const next = editorReducer(state, operation)
  check(next !== state)
  return next.content
}

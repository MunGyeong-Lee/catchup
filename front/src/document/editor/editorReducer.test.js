import { documentFontFamily, loadDocumentFonts } from './editorFonts.js'
import { reconcileEditorState } from './editorHistory.js'
import assert from 'node:assert/strict'
import test from 'node:test'
import { createEditorState, editorReducer, pageLayout } from './editorReducer.js'

const bounds = { x: 0, y: 0, width: 80, height: 30 }
const text = { ...bounds, type: 'TEXT', blockId: crypto.randomUUID(), text: '기존' }
const table = { ...bounds, type: 'TABLE', blockId: crypto.randomUUID(), cells: [['셀']] }
const first = { pageId: crypto.randomUUID(), blocks: [text] }
const second = { pageId: crypto.randomUUID(), blocks: [table] }
const initial = createEditorState({ schemaVersion: 1, pages: [first, second] })
const update = (page, block, changes) => ({ type: 'UPDATE_BLOCK', pageId: page.pageId, blockId: block.blockId, changes })
const undo = { type: 'UNDO' }
const redo = { type: 'REDO' }

test('여러 페이지의 입력과 좌표, 서식을 한 단계씩 복원한다', () => {
  const changes = { text: '수정', x: 12.5, fontFamily: 'serif', fontSize: 14 }
  const cells = { cells: [['수정한 셀']], width: 110, color: '#abcd00' }
  const edited = editorReducer(initial, update(first, text, changes))
  const final = editorReducer(edited, update(second, table, cells))
  assert.deepEqual(final.content.pages[0].blocks[0], { ...text, ...changes })
  assert.deepEqual(final.content.pages[1].blocks[0], { ...table, ...cells })
  const previous = editorReducer(final, undo)
  assert.equal(previous.content, edited.content)
  const original = editorReducer(previous, undo)
  assert.equal(original.content, initial.content)
  assert.deepEqual([redo, redo].reduce(editorReducer, original), final)
})

test('없는 대상, 다른 페이지의 블록, 식별자 변경과 여백 초과는 재실행 이력을 유지한다', () => {
  const state = [update(first, text, { x: 5 }), undo].reduce(editorReducer, initial)
  const target = { pageId: first.pageId, blockId: crypto.randomUUID() }
  for (const command of [
    { ...target, type: 'DELETE_BLOCK' }, { ...target, type: 'MOVE_BLOCK', index: 0 },
    { ...target, type: 'UPDATE_BLOCK', changes: { text: '실패' } },
    update(first, table, { y: 10 }), update(first, text, { blockId: table.blockId }),
    update(first, text, { x: 101 }), update(first, text, { width: 0 }),
    { type: 'ADD_BLOCK', pageId: first.pageId, block: table },
    { type: 'DELETE_PAGE', pageId: crypto.randomUUID() },
  ]) assert.equal(editorReducer(state, command), state)
  assert.equal(editorReducer(state, redo).content.pages[0].blocks[0].x, 5)
  assert.equal(editorReducer(state, update(first, text, { x: 1 })).future.length, 0)
})

test('페이지와 블록 순서는 배열에 반영하고 삭제를 되돌린다', () => {
  const page = { pageId: crypto.randomUUID(), blocks: [] }
  const line = { ...bounds, type: 'LINE', blockId: crypto.randomUUID() }
  const target = { pageId: first.pageId, blockId: line.blockId }
  const sorted = [
    { type: 'ADD_PAGE', page }, { type: 'MOVE_PAGE', pageId: page.pageId, index: 0 },
    { ...target, type: 'ADD_BLOCK', block: line }, { ...target, type: 'MOVE_BLOCK', index: 0 },
  ].reduce(editorReducer, initial)
  assert.deepEqual(sorted.content.pages, [page, { ...first, blocks: [line, text] }, second])
  const deleted = [{ type: 'DELETE_PAGE', pageId: page.pageId }, { ...target, type: 'DELETE_BLOCK' }].reduce(editorReducer, sorted)
  assert.deepEqual(deleted.content, initial.content)
  assert.equal([undo, undo].reduce(editorReducer, deleted).content, sorted.content)
  const single = editorReducer(initial, { type: 'DELETE_PAGE', pageId: second.pageId })
  assert.equal(editorReducer(single, { type: 'DELETE_PAGE', pageId: first.pageId }), single)
})

test('가로 용지와 사용자 여백의 안쪽을 기준으로 경계를 검사한다', () => {
  const page = { ...first, orientation: 'LANDSCAPE', margins: { left: 20, right: 7 } }
  assert.equal(pageLayout(page).innerWidth, 270)
  const state = createEditorState({ schemaVersion: 1, pages: [page] })
  assert.equal(editorReducer(state, update(page, text, { x: 190.001 })), state)
  assert.equal(editorReducer(state, update(page, text, { x: 190 })).content.pages[0].blocks[0].x, 190)
})

test('잠긴 블록의 수정·삭제·순서 변경과 포함 페이지 삭제만 막는다', () => {
  const page = { ...first, blocks: [text, table] }
  const state = createEditorState({ schemaVersion: 1, pages: [page, { ...second, blocks: [] }] })
  const locked = [text.blockId]
  for (const command of [
    update(page, text, { text: '변경' }),
    { type: 'DELETE_PAGE', pageId: page.pageId },
    { type: 'DELETE_BLOCK', pageId: page.pageId, blockId: text.blockId },
    { type: 'MOVE_BLOCK', pageId: page.pageId, blockId: text.blockId, index: 1 },
    { type: 'MOVE_BLOCK', pageId: page.pageId, blockId: table.blockId, index: 0 },
  ]) assert.equal(editorReducer(state, command, locked), state)
  const edit = update(page, table, { cells: [['직접 입력']] })
  const edited = editorReducer(state, edit, locked)
  assert.equal(edited.content.pages[0].blocks[1].cells[0][0], '직접 입력')
  assert.equal(editorReducer(edited, undo, locked).content, state.content)
  assert.equal(editorReducer(state, edit, [page.pageId]), state)
})

test('잠금 전 이력의 실행취소와 재실행도 잠금을 우회할 수 없다', () => {
  const locked = [text.blockId]
  const edited = editorReducer(initial, update(first, text, { x: 5 }))
  const removed = editorReducer(initial, { type: 'DELETE_PAGE', pageId: first.pageId })
  for (const state of [edited, removed]) {
    assert.equal(editorReducer(state, undo, locked), state)
    const previous = editorReducer(state, undo)
    assert.equal(editorReducer(previous, redo, locked), previous)
    assert.equal(editorReducer(previous, redo, []).content, state.content)
  }
})

test('빈 표와 비정형 표는 페이지 추가, 블록 추가, 블록 수정에서 거절한다', () => {
  for (const cells of [undefined, null, [], [[]], [null], [[''], ['a', 'b']], [['a', 1]], '표']) {
    const block = { ...table, blockId: crypto.randomUUID(), cells }
    const page = { pageId: crypto.randomUUID(), blocks: [block] }
    for (const command of [
      { type: 'ADD_PAGE', page }, { type: 'ADD_BLOCK', pageId: first.pageId, block },
      update(second, table, { cells }),
    ]) assert.equal(editorReducer(initial, command), initial)
  }
})

test('AI 갱신 뒤 직접 입력의 실행취소와 재실행은 외부 변경과 페이지 순서를 유지한다', () => {
  const typed = editorReducer(initial, update(first, text, { text: '입력' }))
  const resized = editorReducer(typed, update(first, text, { width: 100 }))
  const state = editorReducer(resized, undo)
  const incoming = structuredClone(state.content)
  incoming.pages[1].blocks[0].cells = [['AI']]
  incoming.pages.reverse()
  const synced = reconcileEditorState(state, incoming)
  const previous = editorReducer(synced, undo, [table.blockId])
  assert.equal(previous.content.pages[1].blocks[0].text, text.text)
  assert.equal(previous.content.pages[0], incoming.pages[0])
  const next = editorReducer(synced, redo)
  assert.equal(next.content.pages[1].blocks[0].width, 100)
  assert.deepEqual(next.content.pages[0].blocks[0].cells, [['AI']])
})

test('같은 필드의 오래된 이력을 건너뛰고 서식만 되돌린다', () => {
  const state = [update(first, text, { text: '중간' }), update(first, text, { text: '최종', color: '#333333' })]
    .reduce(editorReducer, initial)
  const incoming = editorReducer(state, update(first, text, { text: '중간' })).content
  const synced = reconcileEditorState(state, incoming)
  const previous = editorReducer(synced, undo)
  assert.deepEqual(previous.content.pages[0].blocks[0], { ...text, text: '중간' })
  assert.equal(previous.past.length, 0)
})

test('외부에서 추가하거나 편집한 블록을 과거 스냅샷으로 지우지 않는다', () => {
  const shape = { ...bounds, blockId: crypto.randomUUID(), type: 'SHAPE' }
  const state = editorReducer(initial, { type: 'ADD_BLOCK', pageId: first.pageId, block: shape })
  const incoming = editorReducer(state, update(first, shape, { color: '#333333' })).content
  const synced = reconcileEditorState(state, incoming)
  assert.equal(editorReducer(synced, undo), synced)
  const added = editorReducer(state, { type: 'ADD_BLOCK', pageId: first.pageId, block: { ...shape, blockId: crypto.randomUUID() } })
  const previous = editorReducer(reconcileEditorState(state, added.content), undo)
  assert.deepEqual(previous.content.pages[0].blocks, [text, added.content.pages[0].blocks[2]])
})

test('저장한 글꼴을 정적 400 서체에 연결하고 한글 대체 글꼴과 로딩 완료를 보장한다', async () => {
  const sans = '"Catchup Noto Sans KR"'
  assert.equal(documentFontFamily(), sans)
  assert.equal(documentFontFamily('sans-serif'), sans)
  assert.equal(documentFontFamily('Noto Sans KR'), sans)
  assert.equal(documentFontFamily('serif'), '"Catchup Nanum Myeongjo", ' + sans)
  assert.equal(documentFontFamily('monospace'), '"Catchup Nanum Gothic Coding", ' + sans)
  assert.equal(documentFontFamily('system-ui'), sans)

  const requested = []
  const ready = Promise.withResolvers()
  let complete = false
  const pending = loadDocumentFonts({
    load: async (font, sample) => {
      requested.push(font)
      assert.equal(sample, '한글 ABC 123')
      return [{ status: 'loaded' }]
    },
    ready: ready.promise,
  }).then(() => { complete = true })
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(complete, false)
  assert.deepEqual(requested, ['normal 400 11pt "Catchup Noto Sans KR"',
    'normal 400 11pt "Catchup Nanum Myeongjo"', 'normal 400 11pt "Catchup Nanum Gothic Coding"'])
  ready.resolve()
  await pending
  assert.equal(complete, true)
})

test('서체가 없거나 로딩이 실패하면 시스템 글꼴로 편집을 시작하지 않는다', async () => {
  await assert.rejects(loadDocumentFonts({ load: async () => [] }), /unavailable/)
  await assert.rejects(loadDocumentFonts({ load: async () => [{ status: 'error' }] }), /unavailable/)
  await assert.rejects(loadDocumentFonts({ load: async () => { throw new Error('network') } }), /network/)
})

test('순서를 바꾸는 두 페이지 중 하나라도 AI 잠금 상태면 이동과 이력 복원을 막는다', () => {
  const move = { type: 'MOVE_PAGE', pageId: first.pageId, index: 1 }
  const moved = editorReducer(initial, move)
  assert.deepEqual(moved.content.pages, [second, first])
  const restored = editorReducer(moved, undo)
  for (const page of [first, second]) {
    const locked = [page.pageId]
    assert.equal(editorReducer(initial, move, locked), initial)
    assert.equal(editorReducer(moved, undo, locked), moved)
    assert.equal(editorReducer(restored, redo, locked), restored)
  }
})

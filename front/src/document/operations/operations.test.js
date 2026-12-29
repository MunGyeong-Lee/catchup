import test from 'node:test'
import assert from 'node:assert/strict'
import { createEditorState, editorReducer } from '../editor/editorReducer.js'
import { reconcileEditorState } from '../editor/editorHistory.js'
import { changesLockedQuestion } from '../questions/questions.js'
import { createDocumentOperations } from './index.js'

const pageId = crypto.randomUUID()
const blockId = crypto.randomUUID()
const otherId = crypto.randomUUID()
const questionId = crypto.randomUUID()
const selection = { pageId, blockId }
const block = { blockId, type: 'TEXT', x: 0, y: 0, width: 20, height: 10, text: '원본' }
const content = { schemaVersion: 1, pages: [
  { pageId, blocks: [block, { ...block, blockId: otherId }] },
  { pageId: crypto.randomUUID(), blocks: [] },
] }
const update = { type: 'UPDATE_BLOCK', pageId, blockId, changes: { text: 'AI' } }
const text = document => document.pages[0].blocks.map(item => item.text)

function begin(document = content, target = selection) {
  const sessionId = crypto.randomUUID()
  const operations = createDocumentOperations({ sessionId, content: document })
  const request = operations.start(crypto.randomUUID(), target)
  const send = (event, operation) => operations.receive(event, { ...request, operation })
  send('started')
  send('edit_started')
  return { ...operations, request, send, apply: operation => send('document_operation', operation) }
}

test('only matching completion commits all edits as a single undo', () => {
  const ops = begin()
  assert.deepEqual(ops.request.selection, selection)
  assert.throws(() => ops.start(crypto.randomUUID(), selection))
  ops.apply(update)
  ops.apply({ ...update, changes: { color: '#123abc' } })
  const manual = structuredClone(ops.snapshot().content)
  manual.pages[0].blocks[1].text = '직접'
  assert.ok(ops.edit(manual))
  assert.equal(ops.edit(content), false)
  assert.equal(ops.receive('completed', { ...ops.request, requestId: crypto.randomUUID() }), false)
  assert.equal(ops.snapshot().saveBlocked, true)
  assert.deepEqual(text(ops.snapshot().draftContent), ['원본', '직접'])
  assert.equal(ops.undo(), false)
  ops.send('completed')
  assert.equal(ops.snapshot().saveBlocked, false)
  assert.deepEqual(text(ops.snapshot().draftContent), ['AI', '직접'])
  assert.ok(ops.undo())
  assert.deepEqual(ops.snapshot().content.pages[0].blocks[0], block)
  assert.deepEqual(text(ops.snapshot().content), ['원본', '직접'])
  assert.equal(ops.undo(), false)
})

for (const termination of ['stop', 'error', 'invalid']) {
  test(termination + ' restores only AI changes and ignores delayed events', () => {
    const ops = begin()
    ops.apply(update)
    const manual = structuredClone(ops.snapshot().content)
    manual.pages[0].blocks[1].text = '직접'
    ops.edit(manual)
    if (termination === 'stop') ops.stop(ops.request)
    if (termination === 'error') ops.send('error')
    if (termination === 'invalid') assert.throws(() => ops.apply({ ...update, blockId: otherId }))
    assert.equal(ops.apply(update), false)
    assert.equal(ops.send('completed'), false)
    assert.deepEqual(text(ops.snapshot().content), ['원본', '직접'])
    assert.equal(ops.snapshot().saveBlocked, false)
    assert.equal(ops.snapshot().canUndo, false)
    assert.throws(() => ops.start(ops.request.requestId, selection))
  })
}

test('new session rejects stale restoration, changes and completion', () => {
  const ops = begin()
  ops.apply(update)
  ops.switchSession(crypto.randomUUID(), content)
  ops.start(ops.request.requestId, selection)
  assert.equal(ops.stop(ops.request), false)
  assert.equal(ops.apply(update), false)
  assert.equal(ops.send('completed'), false)
  assert.equal(ops.snapshot().saveBlocked, true)
  assert.deepEqual(ops.snapshot().content, content)
})

test('rejects invalid selection, unselected operations, image creation and unsafe values', () => {
  assert.throws(() => begin(content, { pageId, blockId: crypto.randomUUID() }))
  assert.throws(() => begin(content, null).apply(update))
  for (const operation of [
    { type: 'GENERATE_IMAGE', pageId },
    { type: 'ADD_BLOCK', pageId, block: { ...block, blockId: crypto.randomUUID(), type: 'IMAGE' } },
    { ...update, changes: { assetId: crypto.randomUUID() } },
    { ...update, changes: { x: -1 } },
    { ...update, changes: { color: 'url(x)' } },
    { ...update, changes: { text: 5 } },
  ]) assert.throws(() => begin(content, { pageId }).apply(operation))
})

test('page order rollback retains manual edits on another page', () => {
  const ops = begin(content, { pageId })
  ops.apply({ type: 'MOVE_PAGE', pageId, index: 1 })
  const manual = structuredClone(ops.snapshot().content)
  manual.pages[0].blocks.push({ ...block, blockId: crypto.randomUUID() })
  assert.ok(ops.edit(manual))
  ops.stop(ops.request)
  assert.deepEqual(ops.snapshot().content.pages, [content.pages[0], manual.pages[0]])
})

test('only answer changes permitted, code point overflow rolls back', () => {
  const letter = { schemaVersion: 1, questions: [{ questionId, question: '동기', answer: '', maxLength: 1 }] }
  const answer = { type: 'UPDATE_ANSWER', questionId, answer: '😀' }
  const ops = begin(letter, { questionId })
  ops.apply(answer)
  assert.equal(ops.snapshot().content.questions[0].answer, '😀')
  assert.throws(() => ops.apply({ ...answer, answer: '😀가' }))
  assert.deepEqual(ops.snapshot().content, letter)
  assert.throws(() => begin(letter, { questionId }).apply({ ...answer, question: '변경' }))
})

test('existing image can move but cannot be replaced or generated', () => {
  const image = { ...block, type: 'IMAGE', assetId: crypto.randomUUID() }
  const document = { schemaVersion: 1, pages: [{ pageId, blocks: [image] }] }
  const ops = begin(document)
  ops.apply({ ...update, changes: { x: 5 } })
  assert.equal(ops.snapshot().content.pages[0].blocks[0].x, 5)
  assert.throws(() => ops.apply({ ...update, changes: { assetId: crypto.randomUUID() } }))
  assert.deepEqual(ops.snapshot().content, document)
})

test('undo never overwrites a later manual change to the same target', () => {
  const ops = begin()
  ops.apply(update)
  ops.send('completed')
  const manual = structuredClone(ops.snapshot().content)
  manual.pages[0].blocks[0].text = '직접'
  assert.ok(ops.edit(manual))
  assert.equal(ops.snapshot().canUndo, false)
  assert.equal(ops.undo(), false)
  assert.equal(ops.snapshot().content, manual)
})

test('editor selection locks just the most specific target and releases on stop', () => {
  const page = begin(content, { pageId, blockId: null })
  assert.deepEqual(page.snapshot().lockedIds, [pageId])
  page.stop(page.request)
  assert.deepEqual(page.snapshot().lockedIds, [])
  assert.deepEqual(begin().snapshot().lockedIds, [blockId])
})

test('a partial question does not block another answer or leak AI text into a scheduled draft', () => {
  const partial = { questionId: crypto.randomUUID(), question: '', answer: '', maxLength: 500 }
  const target = { questionId, question: '지원 동기', answer: '전', maxLength: 10 }
  const letter = { schemaVersion: 1, questions: [partial, target] }
  const ops = begin(letter, { questionId })
  assert.deepEqual(ops.snapshot().lockedIds, [questionId])
  ops.apply({ type: 'UPDATE_ANSWER', questionId, answer: '작성 중' })
  const manual = { ...partial, answer: '직접' }
  assert.ok(ops.edit({ ...letter, questions: [manual, ops.snapshot().content.questions[1]] }))
  assert.equal(ops.edit(letter), false)
  assert.deepEqual(ops.snapshot().draftContent.questions, [manual, target])
  ops.send('completed')
  assert.equal(ops.snapshot().draftContent.questions[1].answer, '작성 중')
  assert.ok(ops.undo())
  assert.deepEqual(ops.snapshot().content.questions, [manual, target])
})

test('empty table grids and empty rows fail before reaching the editor', () => {
  const table = { ...block, type: 'TABLE', cells: [['a']] }
  const document = { schemaVersion: 1, pages: [{ pageId, blocks: [table] }] }
  for (const cells of [[], [[]], [['a'], []]]) {
    const ops = begin(document)
    assert.throws(() => ops.apply({ ...update, changes: { cells } }), /허용되지 않은/)
    assert.deepEqual(ops.snapshot().draftContent, document)
  }
})

test('editor history keeps manual undo independent after request rollback', () => {
  const ops = begin()
  ops.apply(update)
  const { lockedIds, content: live } = ops.snapshot()
  const state = createEditorState(live)
  assert.equal(editorReducer(state, { ...update, changes: { text: '금지' } }, lockedIds), state)
  const edited = editorReducer(state, { ...update, blockId: otherId, changes: { text: '직접' } }, lockedIds)
  assert.ok(ops.edit(edited.content))
  assert.deepEqual(text(ops.snapshot().draftContent), ['원본', '직접'])
  ops.stop(ops.request)
  const restored = reconcileEditorState(edited, ops.snapshot().content)
  assert.deepEqual(text(restored.content), ['원본', '직접'])
  assert.deepEqual(text(editorReducer(restored, { type: 'UNDO' }).content), ['원본', '원본'])
})

test('external undo respects question locks while request rollback restores the answer', () => {
  const letter = { schemaVersion: 1, questions: [{ questionId, question: '동기', answer: '', maxLength: 10 }] }
  const ops = begin(letter, { questionId })
  ops.apply({ type: 'UPDATE_ANSWER', questionId, answer: '초안' })
  const { lockedIds, content: live } = ops.snapshot()
  assert.ok(changesLockedQuestion(live.questions, letter.questions, lockedIds))
  assert.equal(ops.edit(letter), false)
  assert.ok(ops.stop(ops.request))
  assert.deepEqual(ops.snapshot().draftContent, letter)
})

test('review keeps the original lock and rollback point across corrections, failure and undo', () => {
  for (const outcome of ['commit', 'stop', 'outside']) {
    const ops = begin()
    ops.apply(update)
    const review = ops.beginReview(ops.request, crypto.randomUUID())
    assert.equal(ops.receive('completed', ops.request), false)
    assert.deepEqual(text(review.content), ['AI', '원본'])
    assert.deepEqual(ops.snapshot().lockedIds, [blockId])
    const manual = structuredClone(review.content)
    manual.pages[0].blocks[1].text = '직접'
    assert.ok(ops.edit(manual))
    assert.deepEqual(text(ops.snapshot().draftContent), ['원본', '직접'])
    ops.receive('started', review)
    ops.receive('edit_started', review)
    const operation = { ...update, changes: { text: '보정' } }
    ops.receive('document_operation', { ...review, operation })
    assert.throws(() => ops.beginReview(review, crypto.randomUUID()))
    if (outcome === 'commit') {
      ops.receive('completed', review)
      assert.deepEqual(text(ops.snapshot().content), ['보정', '직접'])
      assert.ok(ops.undo())
    } else if (outcome === 'stop') {
      assert.ok(ops.stop(review))
    } else {
      assert.throws(() => ops.receive('document_operation', { ...review, operation: { ...operation, blockId: otherId } }))
    }
    assert.deepEqual(text(ops.snapshot().content), ['원본', '직접'])
    assert.equal(ops.snapshot().canUndo, false)
    assert.equal(ops.snapshot().saveBlocked, false)
  }
})

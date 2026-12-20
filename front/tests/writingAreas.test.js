import assert from 'node:assert/strict'
import { test } from 'node:test'
import { EditorState, TextSelection } from 'prosemirror-state'
import { addWritingArea, editingPlugins } from '../src/richCommands.js'
import { fromRichDocument, toRichDocument } from '../src/richSchema.js'
import { plainText } from '../src/richText.js'
import { capacityRequest, capacityStatus, currentCharacterCount, reconcileAreas, updateArea } from '../src/writingAreas.js'

test('placing two markers splits text at the caret without losing styles, then retains the links on rename', () => {
  const doc = toRichDocument([{ type: 'TEXT', id: 'heading', text: 'ABCD', runs: [{ text: 'ABCD', bold: true }] }])
  let state = EditorState.create({ doc, selection: TextSelection.create(doc, 3), plugins: editingPlugins(true) })
  state = state.apply(addWritingArea(state))
  state = state.apply(addWritingArea(state))
  const block = reconcileAreas({}, fromRichDocument(state.doc))
  assert.deepEqual(block.content.map(item => item.type), ['TEXT', 'AREA', 'AREA', 'TEXT'])
  assert.equal(plainText(block.content), 'AB\nCD')
  assert.equal(currentCharacterCount(block), 0)
  assert.equal(block.content.at(-1).runs[0].bold, true)
  assert.equal(new Set(block.content.map(item => item.id)).size, 4)
  assert.equal(new Set(block.areas.map(area => area.id)).size, 2)
  const changed = updateArea(block, block.areas[0].id, { name: '기여', ratio: 2 })
  assert.equal(changed.content[1].name, '기여')
  assert.equal(changed.areas[0].ratio, 2)
  const removed = reconcileAreas(changed, changed.content.filter(item => item !== changed.content[2]))
  assert.deepEqual(removed.areas, [changed.areas[0]])
})

test('guide edits may not delete an area and generated content remains associated with its instructions', () => {
  const marker = { type: 'AREA', id: 'marker', areaId: 'project', name: '기여' }
  const doc = toRichDocument([marker, { type: 'TEXT', text: '고정', id: 'fixed' }])
  let state = EditorState.create({ doc, plugins: editingPlugins() })
  state = state.apply(state.tr.delete(0, 1))
  assert.equal(state.doc.firstChild.type.name, 'area')
  const block = { content: [marker], areas: [{ id: 'project', name: '기여', ratio: 2, material: '전환' }] }
  const generated = reconcileAreas(block, [{ id: 'fixed', type: 'TEXT', text: '고정' },
    { id: 'dynamic', type: 'TEXT', text: '작업 👍', areaId: 'project' }])
  assert.equal(currentCharacterCount(generated), 4)
  assert.deepEqual(generated.areas, block.areas)
  assert.equal(currentCharacterCount({ content: generated.content }), 7)
})

test('only layout inputs are measured and overflow always takes priority over the recommended length', () => {
  const request = capacityRequest({ width: 100, height: 10, mode: 'AI', style: { background: { image: 'secret' } },
    areas: [{ id: 'part', ratio: 2, material: 'secret', style: { fontSize: 19 } }], designRequest: 'secret' })
  assert.ok(!request.includes('secret'))
  assert.equal(JSON.parse(request).block.areas[0].style.fontSize, 19)
  assert.equal(capacityStatus(9, { recommended: 10, overflowLines: 1 }), 'overflow')
  assert.equal(capacityStatus(11, { recommended: 10, overflowLines: 0 }), 'warning')
  assert.equal(capacityStatus(10, { recommended: 10, overflowLines: 0 }), 'normal')
})

test('the first explicit marker inherits implicit settings without requesting a second body', () => {
  const configured = updateArea({}, 'body', { style: { fontSize: 14 }, name: '기본 영역' })
  const resolved = reconcileAreas(configured, [{ type: 'AREA', id: 'first', areaId: 'a', name: '작성 영역 1' }])
  assert.deepEqual(resolved.areas, [{ id: 'a', name: '기본 영역', style: { fontSize: 14 }, ratio: 1 }])
  assert.equal(resolved.content[0].name, '기본 영역')
})

test('an empty caret after an area does not consume an extra line of fixed text', () => {
  let state = EditorState.create({ doc: toRichDocument([]), plugins: editingPlugins(true) })
  state = state.apply(addWritingArea(state))
  const markers = fromRichDocument(state.doc)
  assert.deepEqual(markers.map(item => item.type), ['AREA'])
  assert.deepEqual(fromRichDocument(toRichDocument(markers)), markers)
  state = state.apply(state.tr.insertText('추가 문구'))
  assert.equal(plainText(fromRichDocument(state.doc)), '추가 문구')
})

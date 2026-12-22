import assert from 'node:assert/strict'
import { test } from 'node:test'
import { EditorState, TextSelection } from 'prosemirror-state'
import { addDivider, editingPlugins, formatParagraph, formatText } from '../src/richCommands.js'
import { fromRichDocument, toRichDocument } from '../src/richSchema.js'
import { plainText, safeLink } from '../src/richText.js'

const card = { id: 'metrics', type: 'METRIC_CARD', title: '요약', direction: 'ROW', items: [
  { label: '매출', value: '15%', areaId: 'sales' }, { label: '비용', value: '5%', areaId: 'cost' },
] }
const paragraph = { id: 'summary', type: 'TEXT', areaId: 'area', text: '개발 성과\n결과' }

test('mixed paragraph formatting retains identifiers, marks, breaks and plain text', () => {
  const doc = toRichDocument([paragraph, card])
  let state = EditorState.create({ doc, selection: TextSelection.create(doc, 4, 6) })
  const selected = { bold: true, italic: true, underline: true, strike: true, color: '#123456', highlight: '#abcdef',
    fontSize: 22, letterSpacing: -0.5, href: 'https://example.com' }
  for (const [key, value] of Object.entries(selected)) state = state.apply(formatText(state, key, value))
  state = state.apply(formatParagraph(state, { list: 'NUMBER', align: 'CENTER', lineHeight: 180, spaceBefore: 3, indent: 2 }))
  state = state.apply(addDivider(state, '#112233'))
  const result = fromRichDocument(state.doc)
  assert.deepEqual(result[0].runs, [{ text: '개발 ' }, { text: '성과', ...selected }, { text: '\n결과' }])
  assert.equal(result[0].areaId, 'area')
  assert.equal(result[1].color, '#112233')
  assert.equal(plainText(result), '개발 성과\n결과\n\n요약\n매출 15%\n비용 5%')
  assert.deepEqual(fromRichDocument(toRichDocument(result)), result)
})

test('reset changes just the selected text and keeps document defaults independent', () => {
  const doc = toRichDocument([{ ...paragraph, runs: [{ text: paragraph.text, bold: true }] }])
  let state = EditorState.create({ doc, selection: TextSelection.create(doc, 1, 3) })
  state = state.apply(formatText(state, null))
  assert.deepEqual(fromRichDocument(state.doc)[0].runs, [{ text: '개발' }, { text: ' 성과\n결과', bold: true }])
})

test('card structure cannot be removed by a cross-field selection, individual styles remain editable', () => {
  const doc = toRichDocument([card])
  let position
  doc.descendants((node, index) => {
    if (node.attrs.key === 'value' && node.attrs.index === 0) position = index + 1
  })
  let state = EditorState.create({ doc, selection: TextSelection.create(doc, position), plugins: editingPlugins() })
  state = state.apply(formatText(state, 'color', '#abcdef'))
  state = state.apply(state.tr.delete(0, state.doc.content.size))
  const [updated] = fromRichDocument(state.doc)
  assert.deepEqual(updated, { ...card, items: [{ ...card.items[0], valueStyle: { color: '#abcdef' } }, card.items[1]] })
})

test('invalid schemes do not create active links and stale runs cannot overwrite text', () => {
  assert.equal(safeLink('javascript:alert(1)'), null)
  assert.equal(safeLink('file:///etc/hosts'), null)
  assert.equal(safeLink('https://example.com'), 'https://example.com/')
  const [restored] = fromRichDocument(toRichDocument([{ ...paragraph, runs: [{ text: '예전 본문' }] }]))
  assert.equal(restored.text, paragraph.text)
})

test('preserves editable group fields, formatting and area identity across serialization', () => {
  for (const variant of ['COLUMNS', 'TABLE', 'TAGS', 'TIMELINE']) {
    const group = { ...card, areaId: 'body', variant, items: [{ label: 'SQLD', value: '2024.06.21',
      labelStyle: { bold: true }, valueStyle: { fontSize: 11 } }] }
    const doc = toRichDocument([group])
    assert.deepEqual(fromRichDocument(doc), [group])
    assert.equal(plainText([group]), '요약\nSQLD 2024.06.21')
  }
})

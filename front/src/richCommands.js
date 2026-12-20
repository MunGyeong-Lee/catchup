import { baseKeymap, splitBlockAs } from 'prosemirror-commands'
import { history, redo, undo } from 'prosemirror-history'
import { keymap } from 'prosemirror-keymap'
import { NodeSelection, Plugin, TextSelection } from 'prosemirror-state'
import { richSchema } from './richSchema.js'

const { nodes, marks } = richSchema

function cardStructure(doc) {
  const cards = []
  doc.forEach(node => {
    if (node.type === nodes.card) cards.push([node.attrs.source.id,
      ...node.content.content.map(field => [field.attrs.index, field.attrs.key])])
  })
  return JSON.stringify(cards)
}

function areaIds(doc) {
  const ids = []
  doc.forEach(node => {
    if (node.type === nodes.area) ids.push(node.attrs.source.areaId)
  })
  return ids
}

export function editingPlugins(allowAreas = false) {
  const splitParagraph = splitBlockAs(node => {
    const areaId = node.attrs.source?.areaId
    return { type: node.type, attrs: { ...node.attrs, source: areaId ? { areaId } : null } }
  })
  return [
    history(),
    new Plugin({
      filterTransaction(transaction, state) {
        if (!transaction.docChanged) return true
        const ids = areaIds(transaction.doc)
        if (ids.length !== new Set(ids).size) return false
        if (!allowAreas && JSON.stringify(ids) !== JSON.stringify(areaIds(state.doc))) return false
        return cardStructure(state.doc) === cardStructure(transaction.doc)
      },
    }),
    keymap({
      'Mod-z': undo, 'Mod-y': redo, 'Shift-Mod-z': redo,
      'Mod-a'(state, dispatch) {
        const { $from } = state.selection
        if ($from.parent.type === nodes.field) {
          dispatch(state.tr.setSelection(TextSelection.create(state.doc, $from.start(), $from.end())))
        } else {
          dispatch(state.tr.setSelection(TextSelection.between(state.doc.resolve(0), state.doc.resolve(state.doc.content.size))))
        }
        return true
      },
      'Mod-b': toggle('bold'), 'Mod-i': toggle('italic'), 'Mod-u': toggle('underline'),
      Enter(state, dispatch) {
        if ([nodes.divider, nodes.area].includes(state.selection.node?.type)) {
          const position = state.selection.to
          const tr = state.tr
          if (tr.doc.nodeAt(position)?.type !== nodes.paragraph) tr.insert(position, nodes.paragraph.create())
          dispatch(tr.setSelection(TextSelection.create(tr.doc, position + 1)).scrollIntoView())
          return true
        }
        if (state.selection.$from.parent.type === nodes.paragraph) splitParagraph(state, dispatch)
        return true
      },
      'Shift-Enter'(state, dispatch) {
        if (state.selection.$from.parent.type === nodes.paragraph) {
          dispatch(state.tr.replaceSelectionWith(nodes.break.create()).scrollIntoView())
        }
        return true
      },
    }),
    keymap(baseKeymap),
  ]
}

function toggle(key) {
  return (state, dispatch) => {
    if (state.selection.$from.parent.type === nodes.paragraph) {
      dispatch(formatText(state, key, !currentFormat(state)[key]))
    }
    return true
  }
}

export function currentFormat(state) {
  const { empty, $from } = state.selection
  if ($from.parent.type === nodes.field) {
    const { key, style } = $from.parent.attrs
    return { bold: key === 'title', ...style }
  }
  const current = state.storedMarks ?? ((!empty && $from.nodeAfter?.marks) || $from.marks())
  return Object.fromEntries(current.map(mark => [mark.type.name, mark.attrs.value]))
}

export function formatText(state, key, value) {
  const { tr, selection: { empty, from, to, $from } } = state
  if ($from.parent.type === nodes.field) {
    const attrs = $from.parent.attrs
    const style = key ? { ...attrs.style, [key]: value } : {}
    return tr.setNodeMarkup($from.before(), null, { ...attrs, style })
  }
  if (!key) return empty ? tr.setStoredMarks([]) : tr.removeMark(from, to)
  const type = marks[key]
  if (empty) tr.removeStoredMark(type)
  else tr.removeMark(from, to, type)
  if (value != null && value !== false) {
    const mark = type.create({ value })
    if (empty) tr.addStoredMark(mark)
    else tr.addMark(from, to, mark)
  }
  return tr
}

export function formatParagraph(state, patch) {
  const { tr, selection: { from, to } } = state
  state.doc.nodesBetween(from, to, (node, position) => {
    if (node.type === nodes.paragraph) tr.setNodeMarkup(position, null, { ...node.attrs, ...patch })
  })
  return tr
}

export function addDivider(state, color) {
  const { tr, selection: { $from } } = state
  const position = $from.after(1)
  const divider = nodes.divider.create({ color })
  tr.insert(position, $from.node(0).nodeAt(position)?.type === nodes.paragraph
    ? divider : [divider, nodes.paragraph.create()])
  return tr.setSelection(NodeSelection.create(tr.doc, position)).scrollIntoView()
}

// Split the current paragraph at the caret without consuming highlighted text or duplicating its id.
export function addWritingArea(state) {
  const { tr, selection: { $from } } = state
  const original = $from.parent
  const start = $from.before()
  const parts = []
  if ($from.parentOffset) parts.push(original.cut(0, $from.parentOffset))
  const source = { type: 'AREA', id: crypto.randomUUID(), areaId: crypto.randomUUID(),
    name: '작성 영역 ' + (areaIds(state.doc).length + 1) }
  parts.push(nodes.area.create({ source }))
  const next = start + parts.reduce((size, node) => size + node.nodeSize, 0)
  const attrs = $from.parentOffset ? { ...original.attrs, source: null } : original.attrs
  const tail = original.content.cut($from.parentOffset)
  parts.push(nodes.paragraph.create({ ...attrs, caretOnly: !tail.size }, tail))
  tr.replaceWith(start, $from.after(), parts)
  return tr.setSelection(TextSelection.create(tr.doc, next + 1)).scrollIntoView()
}

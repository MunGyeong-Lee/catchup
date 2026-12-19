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

export function editingPlugins() {
  const splitParagraph = splitBlockAs(node => ({ type: node.type, attrs: { ...node.attrs, source: null } }))
  return [
    history(),
    new Plugin({
      filterTransaction: (transaction, state) => !transaction.docChanged
        || cardStructure(state.doc) === cardStructure(transaction.doc),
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
        if (state.selection.node?.type === nodes.divider) {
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

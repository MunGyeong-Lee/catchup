import { Schema } from 'prosemirror-model'
import { color, decorations, pointSize, safeLink, textStyle } from './richText.js'

function markSpec(key) {
  return {
    attrs: { value: { default: true } },
    inclusive: key !== 'href',
    toDOM(mark) {
      const value = mark.attrs.value
      const attrs = { 'data-rich-mark': key, style: decorations[key](value) }
      const href = key === 'href' && safeLink(value)
      return href ? ['a', { ...attrs, href, rel: 'noopener noreferrer', target: '_blank' }, 0] : ['span', attrs, 0]
    },
  }
}

const paragraphDefaults = { align: 'LEFT', lineHeight: 150, indent: 0, spaceBefore: 0, spaceAfter: 0, list: 'NONE' }
const dividerDefaults = { width: 1, color: '#333333', style: 'SOLID' }
function attributes(defaults) {
  return Object.fromEntries(Object.entries(defaults).map(([key, value]) => [key, { default: value }]))
}
const formats = Object.keys(decorations)

// Card fields are isolating text blocks. They can be edited, but not split or lifted out of their card.
export const richSchema = new Schema({
  nodes: {
    doc: { content: '(paragraph | divider | card | area)+' },
    paragraph: {
      content: 'inline*', attrs: attributes({ source: null, caretOnly: false, ...paragraphDefaults }),
      toDOM({ attrs }) {
        const align = { LEFT: 'left', RIGHT: 'right', CENTER: 'center', JUSTIFY: 'justify' }[attrs.align] ?? 'left'
        const style = `text-align:${align};line-height:${Number(attrs.lineHeight) / 100};`
          + `padding-top:${pointSize(attrs.spaceBefore)};padding-bottom:${pointSize(attrs.spaceAfter)};`
          + `margin-left:${pointSize(attrs.indent)}`
        return ['p', { style, 'data-list': attrs.list }, 0]
      },
      parseDOM: [{ tag: 'p' }],
    },
    text: { group: 'inline' },
    break: { group: 'inline', inline: true, selectable: false, linebreakReplacement: true,
      parseDOM: [{ tag: 'br' }], toDOM: () => ['br'] },
    area: {
      atom: true, draggable: true, attrs: { source: {} },
      toDOM({ attrs }) {
        return ['div', { class: 'rich-area', 'data-area-id': attrs.source.areaId }, attrs.source.name]
      },
    },
    divider: {
      attrs: attributes({ source: null, ...dividerDefaults }),
      toDOM({ attrs }) {
        const line = { SOLID: 'solid', DASHED: 'dashed', DOTTED: 'dotted', DOUBLE: 'double' }[attrs.style] ?? 'solid'
        return ['hr', { style: `border-top:${pointSize(attrs.width)} ${line} ${color(attrs.color)}` }]
      },
    },
    card: {
      content: 'field*', isolating: true, selectable: false, attrs: { source: {} },
      toDOM({ attrs }) {
        const item = attrs.source
        const background = item.style?.background?.color ?? item.style?.backgroundColor
        return ['div', { class: 'rich-card', 'data-variant': item.variant, 'data-direction': item.direction ?? 'COLUMN',
          style: '--card-count:' + (item.items?.length || 1) + (background ? ';background-color:' + color(background) : '') }, 0]
      },
    },
    field: {
      content: 'text*', marks: '', isolating: true, selectable: false,
      attrs: attributes({ index: -1, key: 'title', style: {} }),
      toDOM({ attrs }) {
        const title = attrs.key === 'title'
        const label = { title: '제목', value: '값', label: '항목명' }[attrs.key]
        return ['div', { 'data-card-field': attrs.key, 'aria-label': title ? label : `${attrs.index + 1}번째 ${label}`,
          style: textStyle(attrs.style) }, 0]
      },
    },
  },
  marks: Object.fromEntries(formats.map(key => [key, markSpec(key)])),
})

function paragraphNodes(source) {
  const nodes = []
  const runs = source.runs?.length && source.runs.map(run => run.text).join('') === source.text
    ? source.runs : [{ text: source.text ?? '' }]
  for (const run of runs) {
    const marks = formats.filter(key => run[key] != null && run[key] !== false)
      .map(key => richSchema.mark(key, { value: run[key] }))
    for (const [index, line] of run.text.split('\n').entries()) {
      if (index) nodes.push(richSchema.node('break', null, [], marks))
      if (line) nodes.push(richSchema.text(line, marks))
    }
  }
  return nodes
}

function cardFields(source) {
  const fields = []
  function field(item, key, index) {
    if (typeof item[key] !== 'string') return
    fields.push(richSchema.node('field', { key, index, style: item[key + 'Style'] ?? {} },
      item[key] ? [richSchema.text(item[key])] : []))
  }
  field(source, 'title', -1)
  source.items?.forEach((item, index) => {
    field(item, 'label', index)
    field(item, 'value', index)
  })
  return fields
}

export function toRichDocument(content) {
  if (!content?.length) return richSchema.topNodeType.createAndFill()
  const nodes = content.map(source => {
    if (source.type === 'TEXT') return richSchema.node('paragraph', { ...source, source }, paragraphNodes(source))
    if (source.type === 'AREA') return richSchema.node('area', { source })
    if (source.type === 'DIVIDER') return richSchema.node('divider', { ...source, source })
    return richSchema.node('card', { source }, cardFields(source))
  })
  if (content.at(-1).type === 'AREA') nodes.push(richSchema.node('paragraph', { caretOnly: true }))
  return richSchema.node('doc', null, nodes)
}

function readRuns(paragraph) {
  const runs = []
  paragraph.forEach(node => {
    const text = node.isText ? node.text : '\n'
    const style = Object.fromEntries(node.marks.map(mark => [mark.type.name, mark.attrs.value]))
    const previous = runs.at(-1)
    if (previous && Object.keys(previous).length === Object.keys(style).length + 1
      && Object.keys(style).every(key => previous[key] === style[key])) previous.text += text
    else runs.push({ text, ...style })
  })
  return runs
}

export function fromRichDocument(doc) {
  const content = []
  doc.forEach(node => {
    const { source, caretOnly, ...props } = node.attrs
    // The caret following a placeholder must not consume a line in measured or exported content.
    if (caretOnly && !node.content.size && content.at(-1)?.type === 'AREA') return
    if (node.type === richSchema.nodes.area) {
      content.push(source)
      return
    }
    if (node.type === richSchema.nodes.card) {
      const card = structuredClone(source)
      node.forEach(field => {
        const { index, key, style } = field.attrs
        const item = index === -1 ? card : card.items[index]
        item[key] = field.textContent
        if (Object.keys(style).length) item[key + 'Style'] = style
        else delete item[key + 'Style']
      })
      content.push(card)
      return
    }
    const id = source?.id ?? crypto.randomUUID()
    if (node.type === richSchema.nodes.divider) content.push({ ...source, ...props, id, type: 'DIVIDER' })
    else {
      const runs = readRuns(node)
      content.push({ ...source, ...props, id, type: 'TEXT', runs, text: runs.map(run => run.text).join('') })
    }
  })
  return content
}

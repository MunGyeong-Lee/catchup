import { ImageIcon } from 'lucide-react'
import { useLayoutEffect, useRef } from 'react'
import { validCells } from './editorReducer.js'
import { Schema } from 'prosemirror-model'
import { EditorState } from 'prosemirror-state'
import { EditorView } from 'prosemirror-view'
import { keymap } from 'prosemirror-keymap'
import { baseKeymap } from 'prosemirror-commands'
import 'prosemirror-view/style/prosemirror.css'

const schema = new Schema({
  nodes: {
    doc: { content: 'text*', whitespace: 'pre', code: true },
    text: { group: 'inline' },
  },
})

function createTextState(text) {
  return EditorState.create({
    doc: schema.node('doc', null, text ? schema.text(text) : null),
    plugins: [keymap(baseKeymap)],
  })
}

function TextBlock({ text = '', update }) {
  const container = useRef(null)
  const editor = useRef(null)
  const onEdit = useRef(update)
  useLayoutEffect(() => {
    onEdit.current = update
    if (!editor.current) {
      editor.current = new EditorView(container.current, {
        state: createTextState(text),
        attributes: { role: 'textbox', 'aria-label': '텍스트 본문', 'aria-multiline': 'true' },
        dispatchTransaction(transaction) {
          const state = this.state.apply(transaction)
          this.updateState(state)
          if (transaction.docChanged) onEdit.current({ text: state.doc.textContent })
        },
      })
    } else if (editor.current.state.doc.textContent !== text) {
      editor.current.updateState(createTextState(text))
    }
  }, [text, update])
  useLayoutEffect(() => () => {
    editor.current.destroy()
    editor.current = null
  }, [])
  return <div className="de-text" ref={container} />
}

export default function BlockContent({ locked, thumbnail, block, update, resolveAssetUrl }) {
  const { type, text, cells, assetId, color } = block
  switch (type) {
    case 'TEXT':
      return locked ? <div className="de-text" style={{ overflow: 'auto' }}>{text}</div>
        : <TextBlock text={text} update={update} />
    case 'TABLE':
      if (!validCells(cells)) return <span role="alert">표 형식이 올바르지 않습니다.</span>
      return <table><tbody>{cells.map((row, rowIndex) =>
        <tr key={rowIndex}>{row.map((value, columnIndex) =>
          <td key={columnIndex}>
            {thumbnail ? value : <textarea readOnly={locked} aria-label={`${rowIndex + 1}행 ${columnIndex + 1}열`} value={value}
              onChange={event => update({ cells: cells.with(rowIndex, row.with(columnIndex, event.target.value)) })} />}
          </td>)}</tr>)}</tbody></table>
    case 'IMAGE': {
      const url = assetId && resolveAssetUrl?.(assetId)
      return url ? <img src={url} alt={block.alt ?? '문서 이미지'} style={{ objectFit: block.fit ?? 'contain' }} /> : (
        <div className="de-image-placeholder"><ImageIcon aria-hidden="true" size="2em" />이미지 선택</div>
      )
    }
    case 'SHAPE':
      return <div className="de-shape" style={{ background: color ?? 'currentColor', borderRadius: block.round ? '50%' : 0 }} />
    case 'LINE':
      return <div className="de-line" />
    default:
      return type
  }
}

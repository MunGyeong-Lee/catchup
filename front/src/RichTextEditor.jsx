import { useLayoutEffect, useRef, useState } from 'react'
import { createPortal, flushSync } from 'react-dom'
import { EditorState, TextSelection } from 'prosemirror-state'
import { EditorView } from 'prosemirror-view'
import { redo, undo } from 'prosemirror-history'
import { addDivider, addWritingArea, currentFormat, editingPlugins, formatParagraph, formatText } from './richCommands.js'
import { fromRichDocument, richSchema, toRichDocument } from './richSchema.js'
import { safeLink } from './richText.js'
import 'prosemirror-view/style/prosemirror.css'
import './RichTextEditor.css'

const stop = event => event.stopPropagation()

function NumberField({ label, value, min, max, onChange }) {
  function apply(event) {
    const input = event.currentTarget
    if (input.value && input.validity.valid && input.valueAsNumber !== value) onChange(input.valueAsNumber)
    else input.value = value
  }
  return <label>{label}<input key={value} type="number" step="0.1" min={min} max={max}
    defaultValue={value} onBlur={apply} onKeyDown={event => {
      if (event.key === 'Enter') {
        event.preventDefault()
        event.currentTarget.blur()
      }
    }} /></label>
}

function LinkField({ href, onChange }) {
  const [link, setLink] = useState(href ?? '')
  const valid = !link || safeLink(link)
  return <label>링크<input aria-label="링크" type="url" value={link} placeholder="https://" aria-invalid={!valid}
    onChange={event => setLink(event.target.value)} onKeyDown={event => {
      if (event.key === 'Enter') {
        event.preventDefault()
        if (valid) onChange(link || null)
      }
    }} />
    <button type="button" disabled={!valid} onClick={() => onChange(link || null)}>링크 {link ? '적용' : '해제'}</button>
  </label>
}

function RichToolbar({ state, run, body, dividerColor, allowAreas }) {
  const { selection } = state
  const divider = selection.node?.type === richSchema.nodes.divider
  const parent = selection.$from.parent
  const field = parent.type === richSchema.nodes.field
  const paragraph = parent.type === richSchema.nodes.paragraph
  const format = currentFormat(state)
  const change = (key, value) => run(formatText(state, key, value))
  const patch = (key, value) => run(formatParagraph(state, { [key]: value }))
  if (selection.node?.type === richSchema.nodes.area) return <>
    <span>작성 영역 · {selection.node.attrs.source.name}</span>
    {allowAreas && <button type="button" onClick={() => run(state.tr.deleteSelection())}>작성 영역 삭제</button>}
  </>
  if (divider) {
    const attrs = selection.node.attrs
    const update = values => run(state.tr.setNodeMarkup(selection.from, null, { ...attrs, ...values }))
    return <>
      <label>선 색상<input type="color" value={attrs.color} onChange={event => update({ color: event.target.value })} /></label>
      <NumberField label="선 두께" min={0.5} max={10} value={attrs.width} onChange={width => update({ width })} />
      <label>선 종류<select aria-label="선 종류" value={attrs.style} onChange={event => update({ style: event.target.value })}>
        <option value="SOLID">실선</option><option value="DOTTED">점선</option>
        <option value="DASHED">파선</option><option value="DOUBLE">이중선</option>
      </select></label>
    </>
  }
  if (!field && !paragraph) return null
  return <>
    <NumberField label="글자 크기" min={6} max={72} value={format.fontSize ?? body.fontSize ?? 11}
      onChange={size => change('fontSize', size)} />
    {Object.entries({ bold: '굵게', italic: '기울임', underline: '밑줄', strike: '취소선' })
      .filter(([key]) => !field || key === 'bold').map(([key, label]) => (
        <button key={key} type="button" aria-pressed={!!format[key]} onClick={() => change(key, !format[key])}>{label}</button>
      ))}
    <label>글자색<input type="color" value={format.color ?? body.color ?? '#000000'}
      onChange={event => change('color', event.target.value)} /></label>
    <button type="button" onClick={() => change(null)}>서식 초기화</button>
    {paragraph && <>
      <label>형광펜<input type="color" value={format.highlight ?? '#ffff00'}
        onChange={event => change('highlight', event.target.value)} /></label>
      <NumberField label="자간" min={-1} max={20} value={format.letterSpacing ?? 0} onChange={value => change('letterSpacing', value)} />
      <LinkField key={selection.from + ':' + selection.to + ':' + format.href} href={format.href} onChange={value => change('href', value)} />
      <label>문단 정렬<select aria-label="문단 정렬" value={parent.attrs.align} onChange={event => patch('align', event.target.value)}>
        <option value="LEFT">왼쪽</option><option value="CENTER">가운데</option>
        <option value="RIGHT">오른쪽</option><option value="JUSTIFY">양쪽</option>
      </select></label>
      <NumberField label="줄 간격 (%)" min={100} max={300} value={parent.attrs.lineHeight} onChange={value => patch('lineHeight', value)} />
      {Object.entries({ spaceBefore: '문단 앞 간격', spaceAfter: '문단 뒤 간격', indent: '들여쓰기' }).map(([key, label]) =>
        <NumberField key={key} label={label} min={0} max={200} value={parent.attrs[key]} onChange={value => patch(key, value)} />)}
      <label>목록<select aria-label="목록" value={parent.attrs.list} onChange={event => patch('list', event.target.value)}>
        <option value="NONE">없음</option><option value="BULLET">글머리 기호</option><option value="NUMBER">번호 매기기</option>
      </select></label>
      <button type="button" onClick={() => run(addDivider(state, dividerColor))}>구분선 추가</button>
      {allowAreas && <button type="button" onClick={() => run(addWritingArea(state))}>작성 영역 삽입</button>}
    </>}
  </>
}

export function RichTextEditor({ content, onChange, onClose, commonStyle, style, initialPoint, allowAreas, onDraft }) {
  const root = useRef(null)
  const toolbar = useRef(null)
  const editor = useRef(null)
  const [initial] = useState(() => ({ doc: toRichDocument(content), point: initialPoint, onDraft }))
  const [state, setState] = useState(() => EditorState.create({ doc: initial.doc, plugins: editingPlugins(allowAreas) }))
  const [initialState] = useState(state)

  function finish(apply) {
    const view = editor.current
    if (!view) return
    editor.current = null
    if (apply && !initial.doc.eq(view.state.doc)) onChange(fromRichDocument(view.state.doc))
    onClose()
  }

  useLayoutEffect(() => {
    const view = new EditorView(root.current, {
      state: initialState,
      attributes: { role: 'textbox', 'aria-label': '블록 본문 편집', 'aria-multiline': 'true' },
      dispatchTransaction(transaction) {
        const next = this.state.apply(transaction)
        if (this.state.doc !== next.doc) initial.onDraft?.(fromRichDocument(next.doc))
        this.updateState(next)
        setState(next)
      },
      handlePaste(view, event) {
        const text = event.clipboardData?.getData('text/plain')
        if (text) {
          const field = view.state.selection.$from.parent.type === richSchema.nodes.field
          view.dispatch(view.state.tr.insertText(text.replace(/\r\n?|\n/g, field ? ' ' : '\n')))
        }
        return true
      },
    })
    editor.current = view
    view.focus()
    const point = initial.point
    if (point) {
      const hit = view.posAtCoords({ left: point.x, top: point.y })
      if (hit) view.dispatch(view.state.tr.setSelection(TextSelection.near(initial.doc.resolve(hit.pos))))
    }
    return () => view.destroy()
  }, [initial, initialState])

  useLayoutEffect(() => {
    function outside(event) {
      if (!root.current.contains(event.target) && !toolbar.current.contains(event.target)) flushSync(() => finish(true))
    }
    document.addEventListener('pointerdown', outside, true)
    return () => document.removeEventListener('pointerdown', outside, true)
  })

  function run(transaction) {
    const view = editor.current
    view.dispatch(transaction)
    view.focus()
  }
  function shortcuts(event) {
    event.stopPropagation()
    if (event.nativeEvent.isComposing) return
    if (event.key === 'Escape' || (event.key === 'Enter' && (event.metaKey || event.ctrlKey))) {
      event.preventDefault()
      finish(event.key === 'Enter')
    }
  }

  return <>
    <div className="rich-content rich-edit" ref={root} onPointerDown={stop} onMouseDown={stop}
      onClick={stop} onDoubleClick={stop} onKeyDown={shortcuts} />
    {createPortal(<div className="rich-tools" role="toolbar" aria-label="텍스트 서식" ref={toolbar}
      onPointerDown={stop} onClick={stop} onDoubleClick={stop} onKeyDown={shortcuts}
      onMouseDown={event => {
        event.stopPropagation()
        if (event.target.closest('button')) event.preventDefault()
      }}>
      <RichToolbar allowAreas={allowAreas} state={state} run={run} body={{ ...commonStyle?.body, ...style?.body }} dividerColor={commonStyle?.dividerColor} />
      <div className="rich-actions">
        <button type="button" onClick={() => undo(state, run)} disabled={!undo(state)}>본문 실행 취소</button>
        <button type="button" onClick={() => redo(state, run)} disabled={!redo(state)}>본문 다시 실행</button>
        <button type="button" onClick={() => finish(false)}>취소</button>
        <button type="button" onClick={() => finish(true)}>편집 완료</button>
      </div>
    </div>, document.body)}
  </>
}

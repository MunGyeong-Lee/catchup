import { lazy, Suspense, useRef, useState } from 'react'
import { ImageContent, ImageEditor } from './ImageEditor.jsx'
import { RichContent } from './RichContent.jsx'
import WritingSettings from './WritingSettings.jsx'
import { reconcileAreas } from './writingAreas.js'
import { plainText } from './richText.js'
import { FreeformPage } from './FreeformPage.jsx'
import { Background, BlockStyleSettings, CommonStyleSettings, Insets, NumberField } from './FreeformSettings.jsx'
import {
  alignBlocks, allSides, clamp, copyBlocks, dragBounds, getPageLayout, hasContent, mm, newBlockDesign,
  pasteBlocks, patchDesign, removeBlocks, reorderLayers, resizePage, selectedBounds, transformBlocks, updateBlocks,
} from './freeformLayout.js'
import './FreeformEditor.css'

const RichTextEditor = lazy(() => import('./RichTextEditor.jsx').then(module => ({ default: module.RichTextEditor })))

const handles = { nw: '왼쪽 위', n: '위', ne: '오른쪽 위', e: '오른쪽', se: '오른쪽 아래', s: '아래', sw: '왼쪽 아래', w: '왼쪽' }
const typeNames = { TEXT: '텍스트', IMAGE_PLACEHOLDER: '이미지', TABLE: '표' }
const coordinates = { x: '가로 위치', y: '세로 위치', width: '너비', height: '높이' }

function frame(bounds, layout) {
  return {
    left: bounds.x / layout.innerWidth * 100 + '%', top: bounds.y / layout.innerHeight * 100 + '%',
    width: bounds.width / layout.innerWidth * 100 + '%', height: bounds.height / layout.innerHeight * 100 + '%',
  }
}

function Guides({ page, ids, bounds, layout }) {
  const guides = []
  const gaps = []
  for (const [axis, dimension, limit] of [['x', 'width', layout.innerWidth], ['y', 'height', layout.innerHeight]]) {
    const points = box => [box[axis], box[axis] + box[dimension] / 2, box[axis] + box[dimension]]
    const targets = [0, limit / 2, limit]
    for (const block of page.blocks) {
      if (ids.includes(block.id)) continue
      const item = page.design.blocks[block.id]
      targets.push(...points(item))
      const gap = Math.max(item[axis] - (bounds[axis] + bounds[dimension]), bounds[axis] - (item[axis] + item[dimension]))
      if (gap >= 0) gaps.push({ gap, axis })
    }
    for (const value of points(bounds)) {
      const matching = targets.find(target => Math.abs(target - value) < 0.8)
      if (matching !== undefined) guides.push(<span key={axis + value} className={'layout-guide-' + axis}
        style={{ [axis === 'x' ? 'left' : 'top']: matching / limit * 100 + '%' }} />)
    }
  }
  return <>
    {guides}
    <span className="layout-measure">
      {mm(bounds.width)} × {mm(bounds.height)} mm
      {['x', 'y'].map(axis => {
        const distances = gaps.filter(item => item.axis === axis).map(item => item.gap)
        return distances.length ? ` · ${axis === 'x' ? '가로' : '세로'} 간격 ${mm(Math.min(...distances))} mm` : ''
      })}
    </span>
  </>
}

function matchesGroup(page, id) {
  const groupId = page.design.blocks[id].groupId
  return groupId ? page.blocks.filter(block => page.design.blocks[block.id].groupId === groupId).map(block => block.id) : [id]
}

function newBounds(start, end) {
  return { x: mm(Math.min(start.x, end.x)), y: mm(Math.min(start.y, end.y)),
    width: mm(Math.abs(end.x - start.x)), height: mm(Math.abs(end.y - start.y)) }
}

function point(event, layout) {
  const rect = event.currentTarget.getBoundingClientRect()
  return { x: clamp((event.clientX - rect.left) * layout.innerWidth / rect.width, 0, layout.innerWidth),
    y: clamp((event.clientY - rect.top) * layout.innerHeight / rect.height, 0, layout.innerHeight) }
}

export default function FreeformEditor({ page, updatePage, applyToAll, createId, clipboard = [], onCopy,
  fixedBlocks = false, portfolio = false, selectedBlockId, onSelect, getBody, getImage, renderTable }) {
  const surface = useRef(null)
  const drag = useRef(null)
  const [draft, setDraft] = useState(null)
  const [editing, setEditing] = useState(null)
  const [selection, setSelection] = useState([])
  const [grid, setGrid] = useState(false)
  const selected = selectedBlockId === undefined || selectedBlockId === selection[0] ? selection : [selectedBlockId]
  const ids = selected.filter(id => page.design.blocks[id])
  const active = page.blocks.find(block => block.id === ids[0])
  const current = draft?.page ?? page
  const design = active && page.design.blocks[active.id]
  const bounds = active && selectedBounds(current, ids)
  const layout = getPageLayout(page)
  const multiple = ids.length > 1
  const onlyText = ids.every(id => page.blocks.find(item => item.id === id)?.type === 'TEXT')
  const patch = changes => updatePage(updateBlocks(page, ids, changes))
  const copy = () => copyBlocks(page, ids)

  function select(next) {
    setSelection(next)
    onSelect?.(next[0] ?? null)
  }

  function visibleContent(id) {
    const content = page.design.blocks[id].content ?? []
    const text = getBody?.(id)
    if (text == null || plainText(content) === text || content.some(item => item.type === 'AREA')) return content
    return [{ id: content[0]?.id ?? 'body', type: 'TEXT', text }]
  }

  function measuredBlock() {
    const content = editing?.draft ?? visibleContent(active.id)
    return { ...design, ...reconcileAreas(design, content) }
  }

  function beginEditing(block, event) {
    if (!block || block.type === 'TABLE' || editing || surface.current?.closest('fieldset:disabled')) return
    select([block.id])
    setEditing({
      id: block.id,
      point: event && { x: event.clientX, y: event.clientY },
      content: visibleContent(block.id),
    })
  }

  function renderBlock(block, item) {
    if (block.type === 'TABLE') return renderTable?.(block)
    const close = () => setEditing(null)
    if (block.type === 'IMAGE_PLACEHOLDER') {
      const sourceUrl = getImage?.(block.id)
      if (editing?.id !== block.id) return <ImageContent design={item} sourceUrl={sourceUrl} />
      const padding = item.style?.padding ?? {}
      const borders = item.style?.borders ?? {}
      const inset = side => (padding[side] ?? 0) + (borders[side]?.width ?? 0) * 25.4 / 72
      const width = Math.max(0.01, item.width - inset('left') - inset('right'))
      const height = Math.max(0.01, item.height - inset('top') - inset('bottom'))
      return <ImageEditor design={item} sourceUrl={sourceUrl} aspectRatio={width / height} onClose={close}
        onChange={photo => updatePage(updateBlocks(page, [block.id], { photo }))} />
    }
    if (editing?.id === block.id) {
      return (
        <Suspense fallback={<span>편집기 준비 중…</span>}>
          <RichTextEditor content={editing.content} initialPoint={editing.point} onClose={close}
            style={item.style} commonStyle={page.design.commonStyle}
            allowAreas={portfolio && !fixedBlocks && item.mode === 'AI'}
            onDraft={portfolio ? content => setEditing(previous => previous && { ...previous, draft: content }) : undefined}
            onChange={content => updatePage(updateBlocks(page, [block.id], reconcileAreas(item, content)), block.id)} />
        </Suspense>
      )
    }
    const content = visibleContent(block.id)
    return content.length ? <RichContent content={content} areas={item.areas} /> : null
  }

  function chooseBlock(id, event) {
    const group = matchesGroup(page, id)
    if (event.shiftKey || event.ctrlKey || event.metaKey) {
      return ids.includes(id) ? ids.filter(item => !group.includes(item)) : [...ids, ...group]
    }
    return group
  }

  function add(bounds) {
    const id = createId()
    const block = { id, title: '', type: 'TEXT', placement: { row: 1, column: 1, columnSpan: 12, rowSpan: 1 } }
    const zIndex = Math.max(-1, ...Object.values(page.design.blocks).map(item => item.zIndex)) + 1
    updatePage(patchDesign({ ...page, blocks: [...page.blocks, block] }, {
      blocks: { ...page.design.blocks, [id]: newBlockDesign('TEXT', bounds, zIndex) },
    }))
    setSelection([id])
    surface.current?.focus()
  }

  function paste(snapshot) {
    if (!snapshot.length || fixedBlocks) return
    const result = pasteBlocks(page, snapshot, createId)
    updatePage(result.page)
    setSelection(result.ids)
    surface.current?.focus()
  }

  function remove(onlyEmpty) {
    if (fixedBlocks || !active) return
    const targets = ids.filter(id => !onlyEmpty || !hasContent(page.design.blocks[id]))
    if (!targets.length) return
    updatePage(removeBlocks(page, targets))
    select(ids.filter(id => !targets.includes(id)))
  }

  function start(event) {
    if (editing || event.target.closest('[data-image-editor]')) return
    if (!event.isPrimary || event.button !== 0 || event.target.closest('fieldset:disabled, [contenteditable=true], input, textarea')) return
    const handle = event.target.closest('[data-handle]')?.dataset.handle
    const id = Number(event.target.closest('[data-block-id]')?.dataset.blockId)
    if (!id && !handle && fixedBlocks) { select([]); return }
    event.preventDefault()
    surface.current.focus({ preventScroll: true })
    const extend = event.shiftKey || event.ctrlKey || event.metaKey
    const group = handle || (ids.includes(id) && !extend) ? ids : id ? chooseBlock(id, event) : []
    select(group)
    if (extend || (id && !group.length)) return
    event.currentTarget.setPointerCapture(event.pointerId)
    drag.current = { ids: group, handle: handle || (id ? 'move' : 'draw'), start: point(event, layout),
      bounds: group.length ? selectedBounds(page, group) : null, pointerId: event.pointerId }
  }

  function move(event) {
    const action = drag.current
    if (!action || event.pointerId !== action.pointerId) return
    const end = point(event, layout)
    if (action.handle === 'draw') return { drawn: newBounds(action.start, end) }
    const dx = end.x - action.start.x
    const dy = end.y - action.start.y
    if (Math.abs(dx) + Math.abs(dy) < 0.15) return null
    const next = dragBounds(action.bounds, action.handle, dx, dy, layout)
    return { page: transformBlocks(page, action.ids, next) }
  }

  function cancel() {
    drag.current = null
    setDraft(null)
  }

  function finish(event) {
    const result = move(event)
    cancel()
    if (result?.drawn?.width >= 2 && result.drawn.height >= 2) add(result.drawn)
    else if (result?.page) updatePage(result.page)
  }

  function keyDown(event) {
    if (editing || event.target.closest('input,select,textarea,[contenteditable=true]')) return
    const shortcut = event.ctrlKey || event.metaKey
    if (event.key === 'Backspace') { event.preventDefault(); remove(true) }
    if (event.key === 'Escape') { cancel(); select([]) }
    if (shortcut && event.key.toLowerCase() === 'c' && active && onCopy) { event.preventDefault(); onCopy(copy()) }
    if (shortcut && event.key.toLowerCase() === 'v' && clipboard.length) { event.preventDefault(); paste(clipboard) }
    if (shortcut && event.key.toLowerCase() === 'd' && active && !fixedBlocks) { event.preventDefault(); paste(copy()) }
    const delta = { ArrowUp: [0, -1], ArrowDown: [0, 1], ArrowLeft: [-1, 0], ArrowRight: [1, 0] }[event.key]
    if (active && delta) {
      event.preventDefault()
      const step = event.shiftKey ? 5 : 1
      const next = dragBounds(bounds, event.target.dataset.handle ?? 'move', delta[0] * step, delta[1] * step, layout)
      updatePage(transformBlocks(page, ids, next))
    }
  }

  function patchBlock(changes) {
    updatePage({ ...page, blocks: page.blocks.map(item => item.id === active.id ? { ...item, ...changes } : item) })
  }

  const background = page.design.background
  const area = draft?.drawn ?? bounds
  return (
    <div className="freeform-workspace" onKeyDown={keyDown}>
      <section className="freeform-board" aria-label="용지 편집">
        <div className="freeform-bar">
          <label>용지 방향
            <select value={page.orientation} onChange={event => updatePage(resizePage(page, event.target.value, layout.margins))}>
              <option value="PORTRAIT">A4 세로</option><option value="LANDSCAPE">A4 가로</option>
            </select>
          </label>
          <label className="checkbox"><input type="checkbox" checked={grid} onChange={event => setGrid(event.target.checked)} />
            보조 그리드
          </label>
          {!fixedBlocks && <button type="button" className="button-primary" onClick={() => add({
            x: 0, y: 0, width: Math.min(60, layout.innerWidth), height: Math.min(30, layout.innerHeight),
          })}>블록 추가</button>}
        </div>
        <div className="freeform-stage">
          <FreeformPage page={current} selectedIds={ids} showGrid={grid} renderContent={renderBlock} editingId={editing?.id}
            onSelect={(id, event) => { if (!event.detail) select(chooseBlock(id, event)) }}
            surfaceProps={{ ref: surface, tabIndex: 0, 'aria-label': '블록 배치 용지', onPointerDown: start,
              onPointerMove: event => { if (drag.current) setDraft(move(event)) }, onPointerUp: finish,
              onPointerCancel: cancel, onLostPointerCapture: cancel,
              onDoubleClick: event => { beginEditing(active, event) } }}>
            {area && !editing && <div className="freeform-frame" style={frame(area, layout)}>
              {!draft?.drawn && Object.entries(handles).map(([key, label]) => (
                <button type="button" key={key} aria-label={label + ' 크기 조절'} data-handle={key} />
              ))}
            </div>}
            {draft && area && <Guides page={page} ids={ids} bounds={area} layout={layout} />}
          </FreeformPage>
        </div>
        <div className="freeform-bar">
          <span>{layout.innerWidth} × {layout.innerHeight} mm</span>
          <span>{fixedBlocks ? '블록을 끌어 이동' : '빈 곳을 끌어 블록 추가'} · Shift + 클릭으로 다중 선택</span>
        </div>
      </section>
      <section className="freeform-settings" aria-label="블록 설정">
        <details>
          <summary>용지 여백 (mm)</summary>
          <Insets label="용지 여백" value={layout.margins} onChange={margins => updatePage(resizePage(page, page.orientation, margins))} />
        </details>
        <CommonStyleSettings value={page.design.commonStyle} applyToAll={applyToAll}
          onChange={commonStyle => updatePage(patchDesign(page, { commonStyle }))} />
        <Background label="용지 배경" value={background} onChange={value => updatePage(patchDesign(page, { background: value }))} />
        {applyToAll && <button type="button" onClick={() => applyToAll({ background })}>모든 페이지에 배경 적용</button>}
        <div className="freeform-bar">
          {!fixedBlocks && <button type="button" onClick={() => paste(clipboard)} disabled={!clipboard.length}>붙여넣기</button>}
          <span>{ids.length}개 선택</span>
        </div>
        <div className="freeform-layer-list">
          {page.blocks.map((block, index) => (
            <button type="button" key={block.id} aria-pressed={ids.includes(block.id)}
              data-writing-mode={portfolio && block.type === 'TEXT' ? page.design.blocks[block.id].mode : undefined}
              onClick={event => select(chooseBlock(block.id, event))}>{index + 1}. {block.title || typeNames[block.type]}</button>
          ))}
        </div>
        {!active ? <p>블록을 선택하면 위치와 서식을 편집할 수 있어요.</p> : <>
          <div className="freeform-actions">
            {!multiple && active.type !== 'TABLE' && <button type="button" onClick={() => beginEditing(active)}>
              {active.type === 'TEXT' ? '본문 편집' : '이미지 편집'}
            </button>}
            {onCopy && <button type="button" onClick={() => onCopy(copy())}>복사</button>}
            <button type="button" disabled={!clipboard.length} onClick={() => patch({ style: structuredClone(clipboard[0].design.style) })}>
              서식 붙여넣기
            </button>
            {!fixedBlocks && <>
              <button type="button" onClick={() => paste(copy())}>복제</button>
              <button type="button" className="button-danger-text" onClick={() => remove(false)}>블록 삭제</button>
            </>}
            {multiple && <button type="button" onClick={() => patch({ groupId: crypto.randomUUID() })}>그룹 만들기</button>}
            {ids.some(id => page.design.blocks[id].groupId) &&
              <button type="button" onClick={() => patch({ groupId: undefined })}>그룹 해제</button>}
          </div>
          {!multiple && !fixedBlocks && <div className="freeform-fields">
            <label className="field">블록 제목<input value={active.title} onChange={event => patchBlock({ title: event.target.value })} /></label>
            <label className="field">블록 유형
              <select value={active.type} onChange={event => {
                const type = event.target.value
                if (hasContent(design) && !window.confirm('블록 유형을 바꾸면 현재 콘텐츠가 지워져요. 변경할까요?')) return
                const blocks = page.blocks.map(item => item.id === active.id ? { ...item, type } : item)
                updatePage(updateBlocks({ ...page, blocks }, ids, {
                  content: [], photo: undefined, areas: undefined, designRequest: undefined, mode: 'MANUAL',
                  style: { ...design.style, padding: allSides(type === 'TEXT' ? 2 : 0) },
                }))
              }}>
                {Object.entries(typeNames).map(([code, label]) => <option key={code} value={code}>{label}</option>)}
              </select>
            </label>
          </div>}
          <div className="freeform-fields">
            {Object.entries(coordinates).map(([field, label]) => (
              <NumberField key={field} label={label + ' (mm)'} value={bounds[field]} onChange={value => {
                updatePage(transformBlocks(page, ids, { ...bounds, [field]: value }))
              }} />
            ))}
          </div>
          {(!portfolio || onlyText) && <label className="field">최초 작성 방식
            <select aria-label="최초 작성 방식" value={design.mode ?? 'MANUAL'} onChange={event => patch({ mode: event.target.value })}>
              <option value="MANUAL">직접 작성</option><option value="AI">AI 자동 생성</option>
            </select>
          </label>}
          {portfolio && !multiple && active.type === 'TEXT' &&
            <WritingSettings key={active.id} block={measuredBlock()} commonStyle={page.design.commonStyle}
              guide={fixedBlocks} patch={patch} />}
          {!fixedBlocks && !multiple && active.type === 'TEXT' && (!design.content?.length ||
            (design.content.length === 1 && design.content[0].type === 'TEXT' && !design.content[0].runs?.length)) && (
            <label className="field">기본 본문
              <textarea value={design.content?.[0]?.text ?? ''} onChange={event => patch({ content: [{
                id: crypto.randomUUID(), type: 'TEXT', ...design.content?.[0], text: event.target.value,
              }] })} />
            </label>
          )}
          <details>
            <summary>표시 순서와 정렬</summary>
            <div className="freeform-actions">
              {Object.entries({ back: '맨 뒤로', lower: '한 단계 뒤로', raise: '한 단계 앞으로', front: '맨 앞으로' }).map(([action, label]) => (
                <button type="button" key={action} onClick={() => updatePage(reorderLayers(page, ids, action))}>{label}</button>
              ))}
              {Object.entries({ x: ['왼쪽', '가로 중앙', '오른쪽', '가로 균등 간격'], y: ['위쪽', '세로 중앙', '아래쪽', '세로 균등 간격'] })
                .flatMap(([axis, labels]) => labels.map((label, index) => (
                  <button key={label} type="button" disabled={ids.length < (index === 3 ? 3 : 2)}
                    onClick={() => updatePage(alignBlocks(page, ids, axis, ['start', 'center', 'end', 'distribute'][index]))}>
                    {label}
                  </button>
                )))}
            </div>
          </details>
          <BlockStyleSettings commonStyle={page.design.commonStyle} style={design.style} type={active.type} onChange={style => patch({ style })} />
        </>}
      </section>
    </div>
  )
}

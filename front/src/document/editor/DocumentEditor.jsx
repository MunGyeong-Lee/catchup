import { useEffect, useEffectEvent, useLayoutEffect, useRef, useState } from 'react'
import { preload } from 'react-dom'
import { clamp, mm } from '../../freeformLayout.js'
import { createEditorState, editorReducer, pageLayout, validCells } from './editorReducer.js'
import { reconcileEditorState } from './editorHistory.js'
import { documentFontFamily, loadDocumentFonts } from './editorFonts.js'
import sansUrl from '../../../../back/src/main/resources/fonts/noto-sans-kr/NotoSansKR-Regular.ttf?url'
import serifUrl from '../../../../back/src/main/resources/fonts/nanum-myeongjo/NanumMyeongjo-Regular.ttf?url'
import monoUrl from '../../../../back/src/main/resources/fonts/nanum-gothic-coding/NanumGothicCoding-Regular.ttf?url'
import serifLicense from '../../../../back/src/main/resources/fonts/nanum-myeongjo/OFL.txt?url&no-inline'
import monoLicense from '../../../../back/src/main/resources/fonts/nanum-gothic-coding/OFL.txt?url&no-inline'
import BlockContent from './BlockContent.jsx'
import './DocumentEditor.css'

const labels = { TEXT: '텍스트', TABLE: '표', IMAGE: '이미지', SHAPE: '도형', LINE: '선' }
const dimensions = { x: '가로 위치', y: '세로 위치', width: '너비', height: '높이' }

function createBlock(type, page) {
  const { innerWidth, innerHeight } = pageLayout(page)
  const width = Math.min(innerWidth, 70)
  const height = Math.min(innerHeight, type === 'LINE' ? 1 : 25)
  const offset = (page.blocks.length % 8) * 8
  const data = { TEXT: { text: '' }, TABLE: { cells: [['', ''], ['', '']] } }
  return { blockId: crypto.randomUUID(), type, width, height, ...data[type],
    x: Math.min(offset, innerWidth - width), y: Math.min(offset, innerHeight - height) }
}

function NumberField({ label, value, change }) {
  return <label>{label}<input type="number" key={value} defaultValue={value} step="any"
    onKeyDown={event => { if (event.key === 'Enter') event.currentTarget.blur() }}
    onBlur={({ target }) => {
      const next = target.valueAsNumber
      target.value = value
      if (Number.isFinite(next)) change(next)
    }} /></label>
}

function BlockSettings({ block, update, onSelectImage }) {
  const { type, cells } = block
  const imageRequest = useRef(null)
  const [imageError, setImageError] = useState(false)
  useLayoutEffect(() => () => {
    imageRequest.current = null
  }, [block.blockId, block.assetId])

  async function selectImage() {
    const request = Symbol()
    imageRequest.current = request
    setImageError(false)
    try {
      const assetId = await onSelectImage(block)
      if (assetId && imageRequest.current === request) update({ assetId })
    } catch {
      if (imageRequest.current === request) setImageError(true)
    }
  }
  return <>
    {Object.entries(dimensions).map(([key, label]) =>
      <NumberField key={key} label={label + ' (mm)'} value={block[key]} change={value => update({ [key]: mm(value) })} />)}
    {type !== 'IMAGE' && <label>색상<input type="color" value={block.color ?? '#252935'}
      onChange={event => update({ color: event.target.value })} /></label>}
    {['TEXT', 'TABLE'].includes(type) && <>
      <label>글꼴<select value={block.fontFamily ?? 'Noto Sans KR'} onChange={event => update({ fontFamily: event.target.value })}>
        {['Noto Sans KR', 'serif', 'sans-serif', 'monospace'].map(font => <option key={font}>{font}</option>)}
      </select></label>
      <NumberField label="크기 (pt)" value={block.fontSize ?? 11} change={fontSize => fontSize > 0 && update({ fontSize })} />
    </>}
    {type === 'TABLE' && !validCells(cells) &&
      <button type="button" onClick={() => update({ cells: [['']] })}>빈 표로 초기화</button>}
    {type === 'TABLE' && validCells(cells) && <>
      <button type="button" onClick={() => update({ cells: [...cells, cells[0].map(() => '')] })}>행 추가</button>
      <button type="button" onClick={() => update({ cells: cells.map(row => [...row, '']) })}>열 추가</button>
      <button type="button" disabled={cells.length <= 1} onClick={() => update({ cells: cells.slice(0, -1) })}>끝 행 삭제</button>
      <button type="button" disabled={cells[0].length <= 1} onClick={() => update({ cells: cells.map(row => row.slice(0, -1)) })}>끝 열 삭제</button>
    </>}
    {type === 'SHAPE' && <button type="button" onClick={() => update({ round: !block.round })}>{block.round ? '사각형' : '타원'}</button>}
    {type === 'IMAGE' && <>
      <button type="button" disabled={!onSelectImage} onClick={selectImage}>이미지 선택</button>
      {imageError && <span role="alert">이미지를 선택하지 못했습니다.</span>}
      <button type="button" onClick={() => update({ fit: block.fit === 'cover' ? 'contain' : 'cover' })}>
        {block.fit === 'cover' ? '전체 표시' : '채우기'}
      </button>
    </>}
  </>
}

function CanvasBlock({ block, locked, selected, select, update, layout, resolveAssetUrl }) {
  const [preview, setPreview] = useState(null)
  const gesture = useRef(null)
  const bounds = { ...block, ...(!locked && preview) }
  function start(event, resize) {
    event.currentTarget.setPointerCapture(event.pointerId)
    const canvas = event.currentTarget.parentElement.parentElement
    gesture.current = { resize, left: event.clientX, top: event.clientY,
      scale: layout.innerWidth / canvas.getBoundingClientRect().width }
  }
  function move(event) {
    if (!gesture.current) return
    const { left, top, scale, resize } = gesture.current
    const dx = (event.clientX - left) * scale
    const dy = (event.clientY - top) * scale
    const { x, y, width, height } = block
    setPreview(resize ? {
      width: mm(clamp(width + dx, 0.1, layout.innerWidth - x)),
      height: mm(clamp(height + dy, 0.1, layout.innerHeight - y)),
    } : {
      x: mm(clamp(x + dx, 0, layout.innerWidth - width)),
      y: mm(clamp(y + dy, 0, layout.innerHeight - height)),
    })
  }
  function finish(commit) {
    if (commit && preview) update(preview)
    gesture.current = null
    setPreview(null)
  }
  return <div className="de-block" data-selected={selected} onPointerDown={select} onFocus={select}
    style={{ left: bounds.x + 'mm', top: bounds.y + 'mm', width: bounds.width + 'mm', height: bounds.height + 'mm',
      color: block.color ?? '#252935', fontFamily: documentFontFamily(block.fontFamily), fontSize: (block.fontSize ?? 11) + 'pt' }}>
    <BlockContent locked={locked} block={block} update={update} resolveAssetUrl={resolveAssetUrl} />
    {selected && !locked && ['이동', '크기 조절'].map((label, index) =>
      <button key={label} type="button" className={index ? 'de-resize' : 'de-move'} aria-label={label}
        onPointerDown={event => start(event, index)} onPointerMove={move} onPointerUp={() => finish(true)}
        onPointerCancel={() => finish(false)}>{index ? '↘' : '✥'}</button>)}
  </div>
}

// Pass the same content object emitted by onChange. Use a distinct React key for each document session.
export default function DocumentEditor({ content, onChange, resolveAssetUrl, onSelectImage, onSelectionChange, lockedIds = [] }) {
  // Explicit URL imports let Vite serve only these shared font assets outside front/.
  for (const url of [sansUrl, serifUrl, monoUrl]) {
    preload(url, { as: 'font', type: 'font/ttf', crossOrigin: 'anonymous' })
  }
  const [fontStatus, setFontStatus] = useState('loading')
  useEffect(() => {
    let active = true
    loadDocumentFonts(document.fonts).then(
      () => { if (active) setFontStatus('ready') },
      () => { if (active) setFontStatus('failed') },
    )
    return () => { active = false }
  }, [])

  const [state, setState] = useState(() => createEditorState(content))
  const latest = useRef(state)
  const [pageId, setPageId] = useState(null)
  const [blockId, setBlockId] = useState(null)
  useLayoutEffect(() => {
    if (latest.current.content !== content) {
      latest.current = reconcileEditorState(latest.current, content)
      setState(latest.current)
    }
  }, [content])

  const currentProps = useRef({ lockedIds, onChange })
  useLayoutEffect(() => {
    currentProps.current = { lockedIds, onChange }
  }, [lockedIds, onChange])

  function dispatch(command) {
    const next = editorReducer(latest.current, command, currentProps.current.lockedIds)
    if (next === latest.current) return
    latest.current = next
    setState(next)
    currentProps.current.onChange(next.content)
  }

  const { pages } = state.content
  const page = pages.find(item => item.pageId === pageId) ?? pages[0]
  const layout = page && pageLayout(page)
  const pageIndex = pages.indexOf(page)
  const blockIndex = page?.blocks.findIndex(item => item.blockId === blockId)
  const selected = page?.blocks[blockIndex]
  const activePageId = page?.pageId ?? null
  const activeBlockId = selected?.blockId ?? null
  const notifySelection = useEffectEvent((pageId, blockId) => onSelectionChange?.({ pageId, blockId }))
  useLayoutEffect(() => {
    notifySelection(activePageId, activeBlockId)
  }, [activePageId, activeBlockId])

  const pageLocked = lockedIds.includes(activePageId)
  const containsLock = pageLocked || page?.blocks.some(block => lockedIds.includes(block.blockId))
  const selectedLocked = pageLocked || lockedIds.includes(activeBlockId)
  function edit(type, extras) {
    dispatch({ type, pageId: page?.pageId, blockId, ...extras })
  }
  function historyKey(event) {
    if (!(event.metaKey || event.ctrlKey) || event.isComposing) return
    const key = event.key.toLowerCase()
    if (key !== 'z' && key !== 'y') return
    event.preventDefault()
    edit(event.shiftKey || key === 'y' ? 'REDO' : 'UNDO')
  }

  if (fontStatus === 'failed') return <p role="alert">문서 글꼴을 불러오지 못했습니다. 페이지를 새로고침해 주세요.</p>
  if (fontStatus !== 'ready') return <p role="status">문서 글꼴을 불러오는 중입니다.</p>
  return <section className="document-editor" aria-label="자유배치 편집기" onKeyDownCapture={historyKey}>
    <div className="de-tools">
      <button type="button" disabled={editorReducer(state, { type: 'UNDO' }, lockedIds) === state} onClick={() => edit('UNDO')}>실행취소</button>
      <button type="button" disabled={editorReducer(state, { type: 'REDO' }, lockedIds) === state} onClick={() => edit('REDO')}>재실행</button>
      <select aria-label="페이지" value={page?.pageId ?? ''} onChange={event => setPageId(event.target.value)}>
        {pages.map((item, index) => <option key={item.pageId} value={item.pageId}>{index + 1}페이지</option>)}
      </select>
      <button type="button" onClick={() => {
        const added = { pageId: crypto.randomUUID(), blocks: [] }
        edit('ADD_PAGE', { page: added })
        setPageId(added.pageId)
      }}>페이지 추가</button>
      <button type="button" disabled={lockedIds.includes(pages[pageIndex - 1]?.pageId) || pageLocked || pageIndex <= 0} onClick={() => edit('MOVE_PAGE', { index: pageIndex - 1 })}>페이지 앞으로</button>
      <button type="button" disabled={lockedIds.includes(pages[pageIndex + 1]?.pageId) || pageLocked || pageIndex >= pages.length - 1} onClick={() => edit('MOVE_PAGE', { index: pageIndex + 1 })}>페이지 뒤로</button>
      <button type="button" disabled={containsLock || pages.length <= 1} onClick={() => edit('DELETE_PAGE')}>페이지 삭제</button>
    </div>
    {page && <>
      <div className="de-tools">
        {Object.entries(labels).map(([type, label]) =>
          <button key={type} disabled={pageLocked} type="button" onClick={() => {
            const block = createBlock(type, page)
            edit('ADD_BLOCK', { block })
            setBlockId(block.blockId)
          }}>{label} 추가</button>)}
        <select aria-label="블록" value={selected?.blockId ?? ''} onChange={event => setBlockId(event.target.value)}>
          <option value="">선택 해제</option>
          {page.blocks.map((block, index) => <option value={block.blockId} key={block.blockId}>{index + 1}. {labels[block.type]}</option>)}
        </select>
        {selected && !selectedLocked && <>
          <button type="button" disabled={blockIndex === 0 || lockedIds.includes(page.blocks[blockIndex - 1]?.blockId)} onClick={() => edit('MOVE_BLOCK', { index: blockIndex - 1 })}>뒤로 보내기</button>
          <button type="button" disabled={blockIndex === page.blocks.length - 1 || lockedIds.includes(page.blocks[blockIndex + 1]?.blockId)} onClick={() => edit('MOVE_BLOCK', { index: blockIndex + 1 })}>앞으로 가져오기</button>
          <button type="button" onClick={() => edit('DELETE_BLOCK')}>블록 삭제</button>
        </>}
      </div>
      <div className="de-tools">{selectedLocked ? <span role="status">AI 편집 중</span> : selected && <BlockSettings key={blockId} block={selected}
        update={changes => edit('UPDATE_BLOCK', { changes })} onSelectImage={onSelectImage} />}</div>
      <div className="de-scroll" onPointerDown={event => {
        if (!event.target.closest('.de-block')) setBlockId(null)
      }}>
        <div className="de-paper" style={{ width: layout.width + 'mm', height: layout.height + 'mm',
          paddingLeft: layout.margins.left + 'mm', paddingTop: layout.margins.top + 'mm' }}>
          <div className="de-canvas" style={{ width: layout.innerWidth + 'mm', height: layout.innerHeight + 'mm' }}>
            {page.blocks.map(block => <CanvasBlock key={block.blockId} block={block} layout={layout}
              locked={pageLocked || lockedIds.includes(block.blockId)} selected={block === selected} select={() => setBlockId(block.blockId)} resolveAssetUrl={resolveAssetUrl}
              update={changes => edit('UPDATE_BLOCK', { blockId: block.blockId, changes })} />)}
          </div>
        </div>
      </div>
    </>}
    <details>
      <summary>글꼴 라이선스</summary>
      <a href="/fonts/noto-sans-kr/OFL.txt" download>Noto Sans KR</a> ·{' '}
      <a href={serifLicense} download>Nanum Myeongjo</a> ·{' '}
      <a href={monoLicense} download>Nanum Gothic Coding</a>
    </details>
  </section>
}

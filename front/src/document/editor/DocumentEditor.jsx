import DocumentDisclosure from '../DocumentDisclosure.jsx'
import { dragBounds } from './dragBounds.js'
import { createPortal } from 'react-dom'
import { ArrowDown, ArrowUp, ChevronLeft, ChevronRight, FileText, Grid2X2, Image, ListOrdered, Minus, Move, Plus, Redo2, SlidersHorizontal, Square, Trash2, Type, Undo2 } from 'lucide-react'
import { useEffect, useEffectEvent, useLayoutEffect, useRef, useState } from 'react'
import { mm } from '../../freeformLayout.js'
import { createEditorState, editorReducer, pageLayout, validCells } from './editorReducer.js'
import { reconcileEditorState } from './editorHistory.js'
import { documentFontFamily, loadDocumentFonts } from './editorFonts.js'
// Vite 개발 서버가 front 밖의 세 파일만 허용하도록 등록한다. 실제 글꼴 요청은 CSS에 맡긴다.
import '../../../../back/src/main/resources/fonts/noto-sans-kr/NotoSansKR-Regular.ttf?url'
import '../../../../back/src/main/resources/fonts/nanum-myeongjo/NanumMyeongjo-Regular.ttf?url'
import '../../../../back/src/main/resources/fonts/nanum-gothic-coding/NanumGothicCoding-Regular.ttf?url'
import serifLicense from '../../../../back/src/main/resources/fonts/nanum-myeongjo/OFL.txt?url&no-inline'
import monoLicense from '../../../../back/src/main/resources/fonts/nanum-gothic-coding/OFL.txt?url&no-inline'
import BlockContent from './BlockContent.jsx'
import './DocumentEditor.css'

const labels = { TEXT: '텍스트', IMAGE: '이미지', SHAPE: '도형', TABLE: '표', LINE: '선' }
const icons = { TEXT: Type, IMAGE: Image, SHAPE: Square, TABLE: Grid2X2, LINE: Minus }
const pixelsPerMm = 96 / 25.4

function IconButton({ icon: Icon, label, ...props }) {
  return <button type="button" aria-label={label} title={label} {...props}><Icon size={18} aria-hidden="true" /></button>
}

function PageOrder({ compact, canMoveEarlier, canMoveLater, movePage }) {
  const [open, setOpen] = useState(false)
  const trigger = useRef(null)
  const container = useRef(null)
  useEffect(() => {
    if (!open) return
    function closeOutside(event) {
      if (!container.current?.contains(event.target)) setOpen(false)
    }
    document.addEventListener('pointerdown', closeOutside)
    function closeOnWindowBlur() {
      setOpen(false)
    }
    window.addEventListener('blur', closeOnWindowBlur)
    return () => {
      document.removeEventListener('pointerdown', closeOutside)
      window.removeEventListener('blur', closeOnWindowBlur)
    }
  }, [open])

  function close() {
    setOpen(false)
    trigger.current.focus()
  }

  return <div className="de-order" ref={container} onBlur={event => {
    if (!event.currentTarget.contains(event.relatedTarget)) setOpen(false)
  }} onKeyDown={event => {
    if (open && event.key === 'Escape') {
      event.stopPropagation()
      close()
    }
  }}>
    <button type="button" ref={trigger} aria-expanded={open} disabled={!canMoveEarlier && !canMoveLater}
      aria-label="페이지 순서" title={compact ? '페이지 순서' : undefined} onClick={() => setOpen(!open)}>
      {compact ? <ListOrdered size={18} aria-hidden="true" /> : '페이지 순서'}
    </button>
    {open && <div className="de-order-actions" role="group" aria-label="페이지 순서 변경">
      <button type="button" disabled={!canMoveEarlier} onClick={() => {
        close()
        movePage(-1)
      }}>앞으로 한 칸 이동</button>
      <button type="button" disabled={!canMoveLater} onClick={() => {
        close()
        movePage(1)
      }}>뒤로 한 칸 이동</button>
    </div>}
  </div>
}

function blockStyle(block) {
  return { left: block.x + 'mm', top: block.y + 'mm', width: block.width + 'mm', height: block.height + 'mm',
    color: block.color ?? '#252935', fontFamily: documentFontFamily(block.fontFamily), fontSize: (block.fontSize ?? 11) + 'pt' }
}

function Paper({ layout, scale, children }) {
  return <div className="de-frame" style={{ width: layout.width * pixelsPerMm * scale, height: layout.height * pixelsPerMm * scale }}>
    <div className="de-paper" style={{ width: layout.width + 'mm', height: layout.height + 'mm',
      transform: 'scale(' + scale + ')', '--inverse-scale': 1 / scale,
      paddingLeft: layout.margins.left + 'mm', paddingTop: layout.margins.top + 'mm' }}>
      <div className="de-canvas" style={{ width: layout.innerWidth + 'mm', height: layout.innerHeight + 'mm' }}>
        {children}
      </div>
    </div>
  </div>
}

function Thumbnail({ page, resolveAssetUrl }) {
  const layout = pageLayout(page)
  return <span className="de-thumbnail" aria-hidden="true" inert>
    <Paper layout={layout} scale={120 / (layout.width * pixelsPerMm)}>
      {page.blocks.map(block => <div key={block.blockId} className="de-block" style={blockStyle(block)}>
        <BlockContent locked thumbnail block={block} resolveAssetUrl={resolveAssetUrl} />
      </div>)}
    </Paper>
  </span>
}

function EditorStage({ activePageId, layout, selected, tools, children, clearSelection, compact }) {
  const viewport = useRef(null)
  useLayoutEffect(() => {
    viewport.current.scrollTop = 0
    const documentCanvas = viewport.current.closest('.document-canvas')
    if (documentCanvas) documentCanvas.scrollTop = 0
  }, [activePageId])
  const [size, setSize] = useState({ width: 0, height: 0 })
  useLayoutEffect(() => {
    const observer = new ResizeObserver(([entry]) => setSize(entry.contentRect))
    observer.observe(viewport.current)
    return () => observer.disconnect()
  }, [])
  const ratio = Math.min(pixelsPerMm, size.width / layout.width, compact ? Infinity : size.height / layout.height)
  return <div className="de-scroll" ref={viewport} onPointerDown={event => {
    if (!event.target.closest('.de-block, .de-context')) clearSelection()
  }}>
    {ratio > 0 && <div className="de-stage">
      <Paper layout={layout} scale={ratio / pixelsPerMm}>{children(ratio)}</Paper>
      {tools && <ContextTools selected={selected} layout={layout} ratio={ratio}>{tools}</ContextTools>}
    </div>}
  </div>
}

function ContextTools({ selected, layout, ratio, children }) {
  const toolbar = useRef(null)
  const [height, setHeight] = useState(null)
  useLayoutEffect(() => {
    const observer = new ResizeObserver(([entry]) => setHeight(entry.target.offsetHeight))
    observer.observe(toolbar.current)
    return () => observer.disconnect()
  }, [])
  const blockTop = selected ? (layout.margins.top + selected.y) * ratio : 0
  // 측정 전에도 블록 경계를 기준으로 배치해 선택한 글 위에 도구가 그려지지 않게 한다.
  const gap = selected && selected.height * ratio < 24 ? 24 : 18
  const position = height !== null && blockTop >= height + gap
    ? { bottom: layout.height * ratio - blockTop + gap }
    : { top: blockTop + (selected?.height ?? 0) * ratio + gap }
  return <div className="de-context de-tools" ref={toolbar} style={position}>{children}</div>
}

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

function NumberField({ label, value, change, compact }) {
  return <label title={label}>{!compact && label}<input aria-label={label} type="number" key={value} defaultValue={value} step="any"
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
    {type !== 'IMAGE' && <label title="색상"><input aria-label="색상" type="color" value={block.color ?? '#252935'}
      onChange={event => update({ color: event.target.value })} /></label>}
    {['TEXT', 'TABLE'].includes(type) && <>
      <label title="글꼴"><select aria-label="글꼴" value={block.fontFamily ?? 'Noto Sans KR'} onChange={event => update({ fontFamily: event.target.value })}>
        {['Noto Sans KR', 'serif', 'sans-serif', 'monospace'].map(font => <option key={font}>{font}</option>)}
      </select></label>
      <NumberField compact label="크기 (pt)" value={block.fontSize ?? 11} change={fontSize => fontSize > 0 && update({ fontSize })} />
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
    <details className="de-geometry">
      <summary aria-label="위치와 크기" title="위치와 크기"><SlidersHorizontal size={17} /></summary>
      <div>
    {Object.entries(dimensions).map(([key, label]) =>
      <NumberField key={key} label={label + ' (mm)'} value={block[key]} change={value => update({ [key]: mm(value) })} />)}
      </div>
    </details>
  </>
}

const blockHandles = [
  { label: '이동' },
  { label: '왼쪽 위 크기 조절', corner: 'nw' },
  { label: '오른쪽 위 크기 조절', corner: 'ne' },
  { label: '왼쪽 아래 크기 조절', corner: 'sw' },
  { label: '오른쪽 아래 크기 조절', corner: 'se' },
]

function CanvasBlock({ block, ratio, locked, selected, select, update, layout, resolveAssetUrl }) {
  const [preview, setPreview] = useState(null)
  const gesture = useRef(null)
  const bounds = { ...block, ...(!locked && preview) }
  const leftSpace = (layout.margins.left + bounds.x) * ratio
  const rightSpace = (layout.width - layout.margins.left - bounds.x - bounds.width) * ratio
  const moveSide = leftSpace >= 50 ? 'left' : rightSpace >= 50 ? 'right' : 'center'
  function start(event, corner) {
    if (!event.isPrimary || event.button !== 0) return
    event.currentTarget.setPointerCapture(event.pointerId)
    const canvas = event.currentTarget.parentElement.parentElement
    gesture.current = { corner, left: event.clientX, top: event.clientY,
      scale: layout.innerWidth / canvas.getBoundingClientRect().width }
  }
  function move(event) {
    if (!gesture.current || !event.isPrimary) return
    const { left, top, scale, corner } = gesture.current
    setPreview(dragBounds(block, layout, corner, (event.clientX - left) * scale, (event.clientY - top) * scale))
  }
  function finish(event) {
    if (!event.isPrimary) return
    if (event.type === 'pointerup' && gesture.current && preview && !locked) update(preview)
    gesture.current = null
    setPreview(null)
  }
  return <div className="de-block" data-selected={selected} onPointerDown={select} onFocus={select}
    style={blockStyle(bounds)}>
    <BlockContent locked={locked} block={block} update={update} resolveAssetUrl={resolveAssetUrl} />
    {selected && !locked && blockHandles.map(({ label, corner }) =>
      <button key={label} type="button" className={corner ? 'de-resize' : 'de-move'} data-corner={corner} data-move-side={corner ? undefined : moveSide} aria-label={label}
        onPointerDown={event => start(event, corner)} onPointerMove={move} onPointerUp={finish}
        onPointerCancel={finish} onLostPointerCapture={finish}>{!corner && <Move size={15} />}</button>)}
  </div>
}

// Pass the same content object emitted by onChange. Use a distinct React key for each document session.
export default function DocumentEditor({ content, onChange, resolveAssetUrl, onSelectImage, onSelectionChange, lockedIds = [], variant = 'template', historyTarget }) {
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
  const [panel, setPanel] = useState('페이지')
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
  const compact = variant === 'document'
  const history = <div className="de-history">
    <IconButton icon={Undo2} label="실행취소" disabled={editorReducer(state, { type: 'UNDO' }, lockedIds) === state} onClick={() => edit('UNDO')} />
    <IconButton icon={Redo2} label="재실행" disabled={editorReducer(state, { type: 'REDO' }, lockedIds) === state} onClick={() => edit('REDO')} />
  </div>
  const addPage = <button type="button" className="de-add" aria-label="페이지 추가" title="페이지 추가" onClick={() => {
    const added = { pageId: crypto.randomUUID(), blocks: [] }
    edit('ADD_PAGE', { page: added })
    setPageId(added.pageId)
    setPanel('페이지')
  }}><Plus size={16} /><span>페이지 추가</span></button>
  const pagePicker = <select aria-label="페이지" value={activePageId ?? ''} onChange={event => setPageId(event.target.value)}>
    {pages.map((item, index) => <option key={item.pageId} value={item.pageId}>{index + 1}페이지</option>)}
  </select>
  const paging = (
    <div className="de-paging">
      <IconButton icon={ChevronLeft} label="이전 페이지" disabled={pageIndex <= 0} onClick={() => setPageId(pages[pageIndex - 1].pageId)} />
      {compact ? <div className="de-page-count">
        <span aria-hidden="true"><strong>{pageIndex + 1}</strong> / {pages.length}</span>
        {pagePicker}
      </div> : pagePicker}
      <IconButton icon={ChevronRight} label="다음 페이지" disabled={pageIndex >= pages.length - 1} onClick={() => setPageId(pages[pageIndex + 1].pageId)} />
    </div>
  )
  const pageTools = <div className="de-page-tools">
    {!compact && paging}
    <PageOrder compact={compact} canMoveEarlier={!pageLocked && pageIndex > 0 && !lockedIds.includes(pages[pageIndex - 1].pageId)}
      canMoveLater={!pageLocked && pageIndex < pages.length - 1 && !lockedIds.includes(pages[pageIndex + 1].pageId)}
      movePage={offset => edit('MOVE_PAGE', { index: pageIndex + offset })} />
    <IconButton icon={Trash2} className="de-page-delete" label="페이지 삭제" disabled={containsLock || pages.length <= 1} onClick={() => edit('DELETE_PAGE')} />
    {compact && addPage}
  </div>
  const blockPicker = <select aria-label="블록" value={activeBlockId ?? ''} onChange={event => setBlockId(event.target.value)}>
    <option value="">선택 해제</option>
    {page?.blocks.map((block, index) => <option value={block.blockId} key={block.blockId}>{index + 1}. {labels[block.type]}</option>)}
  </select>
  const tools = selectedLocked ? <span role="status">AI 편집 중</span> : selected && <>
    <BlockSettings key={blockId} block={selected} update={changes => edit('UPDATE_BLOCK', { changes })} onSelectImage={onSelectImage} />
    <IconButton icon={ArrowDown} label="뒤로 보내기" disabled={blockIndex === 0 || lockedIds.includes(page.blocks[blockIndex - 1]?.blockId)} onClick={() => edit('MOVE_BLOCK', { index: blockIndex - 1 })} />
    <IconButton icon={ArrowUp} label="앞으로 가져오기" disabled={blockIndex === page.blocks.length - 1 || lockedIds.includes(page.blocks[blockIndex + 1]?.blockId)} onClick={() => edit('MOVE_BLOCK', { index: blockIndex + 1 })} />
    <IconButton icon={Trash2} className="de-delete" label="블록 삭제" onClick={() => edit('DELETE_BLOCK')} />
  </>
  const insertButtons = page && Object.entries(labels).map(([type, label]) => {
    const Icon = icons[type]
    return <button key={type} disabled={pageLocked} type="button" aria-label={label + ' 추가'} title={label + ' 추가'} onClick={() => {
      const block = createBlock(type, page)
      edit('ADD_BLOCK', { block })
      setBlockId(block.blockId)
    }}><Icon size={18} /><span>{label}</span></button>
  })
  return <section className="document-editor" data-variant={variant} aria-label="자유배치 편집기" onKeyDownCapture={historyKey}>
    {historyTarget ? createPortal(history, historyTarget) : history}
    <div className="de-tools de-insert">
      {compact ? <>
        <div className="de-block-insert" role="group" aria-label="블록 삽입">{insertButtons}</div>
        <div className="de-page-controls" role="group" aria-label="페이지 도구">{paging}{pageTools}</div>
        {blockPicker}
      </> : insertButtons}
    </div>
    <div className="de-workspace">
      {!compact && <aside className="de-sidebar">
        <div className="de-switch">{['페이지', '블록'].map(name =>
          <button key={name} type="button" aria-pressed={panel === name} onClick={() => setPanel(name)}>{name}</button>)}</div>
        <div className="de-list">
          {panel === '페이지' ? pages.map((item, index) =>
            <button key={item.pageId} type="button" aria-label={index + 1 + '페이지'} aria-current={item === page ? 'page' : undefined} onClick={() => setPageId(item.pageId)}>
              <Thumbnail page={item} resolveAssetUrl={resolveAssetUrl} />{index + 1}
            </button>) : <>
              {blockPicker}
              {page?.blocks.map((block, index) => <button type="button" key={block.blockId} aria-pressed={block === selected}
                onClick={() => setBlockId(block.blockId)}>{index + 1}. {block.text || labels[block.type]}</button>)}
            </>}
        </div>
        {pageTools}
        {addPage}
      </aside>}
      {page && <EditorStage activePageId={activePageId} layout={layout} compact={compact} selected={selected} tools={tools} clearSelection={() => setBlockId(null)}>
        {ratio => page.blocks.map(block => <CanvasBlock ratio={ratio} key={block.blockId} block={block} layout={layout}
          locked={pageLocked || lockedIds.includes(block.blockId)} selected={block === selected} select={() => setBlockId(block.blockId)} resolveAssetUrl={resolveAssetUrl}
          update={changes => edit('UPDATE_BLOCK', { blockId: block.blockId, changes })} />)}
      </EditorStage>}
    </div>
    <DocumentDisclosure icon={FileText} title="글꼴 라이선스">
      <a href="/fonts/noto-sans-kr/OFL.txt" download>Noto Sans KR</a>
      <a href={serifLicense} download>Nanum Myeongjo</a>
      <a href={monoLicense} download>Nanum Gothic Coding</a>
    </DocumentDisclosure>
  </section>
}

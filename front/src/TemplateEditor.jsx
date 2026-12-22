import ReferenceSuggestion from './ReferenceSuggestion.jsx'
import WritingScopes from './WritingScopes.jsx'
import { proposalSettings, templateScopes } from './writingScopes.js'
import { useUnsavedChanges } from './workspaceNavigation.js'
import { apiFetch } from './apiFetch.js'
import { useEffect, useRef, useState } from 'react'
import CareerLibraryHeader from './CareerLibraryHeader.jsx'
import { PageState } from './UiFeedback.jsx'
import {
  adjustGridPlacement, buildTemplateRequest, gridColumnCount, isParagraphTemplate, overlappingBlockIds,
  placementsOverlap, restoreTemplateDraft, templateDocumentTypes,
} from './templateDraft.js'
import FreeformEditor from './FreeformEditor.jsx'
import { convertGridPage, createFreeformPage, patchDesign } from './freeformLayout.js'
import './TemplateEditor.css'

const defaultGridRowCount = 16
const blockTypes = { TEXT: '텍스트', IMAGE_PLACEHOLDER: '이미지 자리' }
const resizeHandles = {
  nw: '왼쪽 위', n: '위', ne: '오른쪽 위', e: '오른쪽',
  se: '오른쪽 아래', s: '아래', sw: '왼쪽 아래', w: '왼쪽',
}
const arrowOffsets = { ArrowUp: [-1, 0], ArrowDown: [1, 0], ArrowLeft: [0, -1], ArrowRight: [0, 1] }

function gridCell(event, gridRowCount) {
  const bounds = event.currentTarget.getBoundingClientRect()
  const row = Math.floor((event.clientY - bounds.top) * gridRowCount / bounds.height) + 1
  const column = Math.floor((event.clientX - bounds.left) * gridColumnCount / bounds.width) + 1
  return {
    row: Math.max(1, Math.min(gridRowCount, row)),
    column: Math.max(1, Math.min(gridColumnCount, column)),
  }
}

function gridArea(start, end) {
  return {
    row: Math.min(start.row, end.row),
    column: Math.min(start.column, end.column),
    rowSpan: Math.abs(end.row - start.row) + 1,
    columnSpan: Math.abs(end.column - start.column) + 1,
  }
}

function gridStyle(placement) {
  return { gridRow: placement.row + ' / span ' + placement.rowSpan,
    gridColumn: placement.column + ' / span ' + placement.columnSpan }
}

function moveItem(items, index, offset) {
  const nextItems = [...items]
  const [item] = nextItems.splice(index, 1)
  nextItems.splice(index + offset, 0, item)
  return nextItems
}

function GridPageEditor({ page, overlapIds, updatePage, createId }) {
  const gridRowCount = page.blocks.reduce((rowCount, { placement }) => (
    Math.max(rowCount, placement.row + placement.rowSpan - 1)
  ), defaultGridRowCount)
  const dragStart = useRef(null)
  const [selection, setSelection] = useState(null)
  const [selectedBlockId, setSelectedBlockId] = useState(null)
  const selectionOverlaps = selection && overlapsBlock(selection.placement, selection.blockId)

  function overlapsBlock(placement, excludedBlockId) {
    return page.blocks.some(block => block.id !== excludedBlockId && placementsOverlap(placement, block.placement))
  }

  function addBlock(placement) {
    const id = createId()
    setSelectedBlockId(id)
    updatePage({ blocks: [...page.blocks, { id, type: 'TEXT', title: '', placement }] })
  }

  function adjustWithKeyboard(event, block, handle) {
    if (!Object.hasOwn(arrowOffsets, event.key)) return
    event.preventDefault()
    const [rowOffset, columnOffset] = arrowOffsets[event.key]
    changeBlock(block.id, {
      placement: adjustGridPlacement(block.placement, handle, rowOffset, columnOffset, gridRowCount),
    })
  }

  function startSelection(event) {
    if (!event.isPrimary || event.button !== 0 || event.currentTarget.closest('fieldset:disabled')) return
    const cell = gridCell(event, gridRowCount)
    const blockElement = event.target.closest('.template-preview-block')
    const block = blockElement && page.blocks.find(item => item.id === Number(blockElement.dataset.blockId))
    const handle = event.target.closest('[data-handle]')?.dataset.handle ?? 'move'
    setSelectedBlockId(block?.id ?? null)
    event.preventDefault()
    event.currentTarget.focus({ preventScroll: true })
    event.currentTarget.setPointerCapture(event.pointerId)
    dragStart.current = { cell, block, handle, pointerId: event.pointerId }
    setSelection({ placement: block ? block.placement : gridArea(cell, cell), blockId: block?.id })
  }

  function getSelection(event) {
    const drag = dragStart.current
    if (!drag || event.pointerId !== drag.pointerId) return null
    const end = gridCell(event, gridRowCount)
    if (!drag.block) return gridArea(drag.cell, end)
    return adjustGridPlacement(drag.block.placement, drag.handle,
      end.row - drag.cell.row, end.column - drag.cell.column, gridRowCount)
  }

  function updateSelection(event) {
    const placement = getSelection(event)
    if (placement) setSelection({ placement, blockId: dragStart.current.block?.id })
  }

  function cancelSelection() {
    dragStart.current = null
    setSelection(null)
  }

  function finishSelection(event) {
    const placement = getSelection(event)
    if (!placement) return
    const { block } = dragStart.current
    cancelSelection()
    if (!block) addBlock(placement)
    else if (placement.row !== block.placement.row || placement.column !== block.placement.column
      || placement.rowSpan !== block.placement.rowSpan || placement.columnSpan !== block.placement.columnSpan) {
      changeBlock(block.id, { placement })
    }
  }

  let firstFreeCell
  for (let row = 1; row <= gridRowCount && !firstFreeCell; row += 1) {
    for (let column = 1; column <= gridColumnCount && !firstFreeCell; column += 1) {
      const cell = { row, column, rowSpan: 1, columnSpan: 1 }
      if (!overlapsBlock(cell)) firstFreeCell = cell
    }
  }

  function changeBlock(blockId, changes) {
    updatePage({ blocks: page.blocks.map(block => block.id === blockId ? { ...block, ...changes } : block) })
  }

  return (
    <div className="template-grid-workspace" onKeyDown={event => {
      if (event.key !== 'Backspace' || selectedBlockId == null || event.target.closest('input,select,textarea,[contenteditable=true]')) return
      event.preventDefault()
      updatePage({ blocks: page.blocks.filter(item => item.id !== selectedBlockId) })
      setSelectedBlockId(null)
    }}>
      <section className="template-grid-canvas" aria-label="용지 편집">
        <div className="template-grid-toolbar">
          <div>
            <h2>배치 용지</h2>
            <p className="template-drag-hint">빈 곳을 드래그해 블록을 추가하세요. 블록 안쪽을 끌면 이동하고, 변이나 모서리를 끌면 크기가 바뀝니다.</p>
          </div>
          <label className="template-orientation">
            <span>용지 방향</span>
            <select value={page.orientation} onChange={event => updatePage({ orientation: event.target.value })}>
              <option value="PORTRAIT">세로</option>
              <option value="LANDSCAPE">가로</option>
            </select>
          </label>
        </div>
        <div className="template-grid-stage">
          <div className="template-grid-preview" tabIndex={0} data-orientation={page.orientation} aria-label="블록 배치 용지"
            style={{ '--template-grid-rows': gridRowCount, '--template-grid-columns': gridColumnCount }}
            onPointerDown={startSelection} onPointerMove={updateSelection}
            onPointerUp={finishSelection} onPointerCancel={cancelSelection} onLostPointerCapture={cancelSelection}>
            {page.blocks.map((block, index) => (
              <div key={block.id} className="template-preview-block" data-type={block.type} data-block-id={block.id}
                data-overlap={overlapIds.has(block.id)} data-selected={selectedBlockId === block.id}
                style={gridStyle(block.placement)} onFocus={() => setSelectedBlockId(block.id)}>
                <button type="button" className="template-block-move" aria-label={`블록 ${index + 1} 이동`}
                  onKeyDown={event => adjustWithKeyboard(event, block, 'move')}>
                  <span>{index + 1}. {block.title || blockTypes[block.type]}</span>
                </button>
                {Object.entries(resizeHandles).map(([handle, label]) => (
                  <button key={handle} type="button" className="template-block-resize" data-handle={handle}
                    aria-label={`블록 ${index + 1} ${label} 크기 조절`}
                    onKeyDown={event => adjustWithKeyboard(event, block, handle)} />
                ))}
              </div>
            ))}
            {selection && <div className="template-grid-selection" data-overlap={Boolean(selectionOverlaps)}
              style={gridStyle(selection.placement)} />}
          </div>
        </div>
        <div className="template-grid-footer">
          <button type="button" disabled={!firstFreeCell}
            onClick={() => addBlock(firstFreeCell)}>첫 빈 칸에 블록 추가</button>
          <FieldError message={overlapIds.size ? '블록이 겹칩니다.' : ''} />
        </div>
      </section>
      <section className="template-grid-fields" aria-label="블록 설정">
        <h2>블록 설정</h2>
        {page.blocks.length === 0 && (
          <p className="template-grid-empty">영역을 만들면 여기에 제목과 유형을 입력할 수 있어요.</p>
        )}
        {page.blocks.map((block, index) => (
          <fieldset key={block.id} className="template-block" data-selected={selectedBlockId === block.id}
            onPointerDown={() => setSelectedBlockId(block.id)} onFocus={() => setSelectedBlockId(block.id)}>
            <legend>
              블록 {index + 1}
              {overlapIds.has(block.id) && <span className="template-overlap-label">겹침</span>}
            </legend>
            <label className="field">
              블록 유형
              <select value={block.type} onChange={event => changeBlock(block.id, { type: event.target.value })}>
                {Object.entries(blockTypes).map(([code, label]) => <option key={code} value={code}>{label}</option>)}
              </select>
            </label>
            <label className="field">
              블록 제목
              <input value={block.title} onChange={event => changeBlock(block.id, { title: event.target.value })} />
            </label>
            <button type="button" className="button-danger-text" onClick={() => {
              updatePage({ blocks: page.blocks.filter(item => item.id !== block.id) })
            }}>블록 {index + 1} 삭제</button>
          </fieldset>
        ))}
      </section>
    </div>
  )
}

function ParagraphPageEditor({ page, updatePage, createId }) {
  return (
    <>
      <p className="template-heading-slot">소제목</p>
      <ol className="template-paragraphs" aria-label="문단 순서">
        {page.paragraphs.map((paragraphId, index) => (
          <li key={paragraphId} data-paragraph-key={paragraphId}>
            <span>문단 {index + 1}</span>
            <div className="template-actions">
              <button type="button" disabled={index === 0}
                aria-label={`문단 ${index + 1} 위로 이동`}
                onClick={() => updatePage({ paragraphs: moveItem(page.paragraphs, index, -1) })}>↑</button>
              <button type="button" disabled={index === page.paragraphs.length - 1}
                aria-label={`문단 ${index + 1} 아래로 이동`}
                onClick={() => updatePage({ paragraphs: moveItem(page.paragraphs, index, 1) })}>↓</button>
              <button type="button" className="button-danger-text" aria-label={`문단 ${index + 1} 삭제`}
                onClick={() => updatePage({ paragraphs: page.paragraphs.filter(id => id !== paragraphId) })}>삭제</button>
            </div>
          </li>
        ))}
      </ol>
      <button type="button" onClick={() => updatePage({
        paragraphs: [...page.paragraphs, createId()],
      })}>문단 추가</button>
    </>
  )
}

function FieldError({ id, message }) {
  return message ? <p className="template-field-error" id={id} role="alert">{message}</p> : null
}

function TemplateEditorFrame({ onBack, saving, heading, children }) {
  return (
    <div className="career-library career-editor">
      <CareerLibraryHeader />
      <main className="registration template-editor">
        <header className="editor-heading">
          <button type="button" className="career-editor-back" onClick={onBack} disabled={saving}>← 템플릿</button>
          <h1>{heading}</h1>
        </header>
        {children}
      </main>
    </div>
  )
}

function StoredTemplateEditor({ templateId, onBack, onSaved, onRequestDelete, notify }) {
  const [result, setResult] = useState(null)
  const [retry, setRetry] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    apiFetch(`/api/templates/${templateId}`, { signal: controller.signal, cache: 'no-store' })
      .then(async response => {
        if (controller.signal.aborted) return
        if (response.status === 404) {
          setResult({ missing: true })
          return
        }
        if (!response.ok) throw new Error('Template detail request failed')
        const payload = await response.json()
        if (payload?.error !== null || payload.response?.template_id !== templateId) {
          throw new Error('Invalid template detail response')
        }
        const draft = restoreTemplateDraft(payload.response)
        if (!controller.signal.aborted) setResult({ draft })
      })
      .catch(() => {
        if (!controller.signal.aborted) setResult({ failed: true })
      })
    return () => controller.abort()
  }, [templateId, retry])

  if (result?.draft) {
    return <TemplateForm templateId={templateId} draft={result.draft} onBack={onBack}
      onSaved={onSaved} onRequestDelete={onRequestDelete} notify={notify} />
  }
  return (
    <TemplateEditorFrame heading="템플릿 상세" onBack={onBack}>
      {!result && <PageState kind="loading" title="템플릿 상세를 불러오는 중이에요." />}
      {result?.missing && <PageState kind="error" title="템플릿을 찾을 수 없어요." />}
      {result?.failed && (
        <PageState kind="error" title="템플릿 상세를 불러오지 못했어요.">
          <button type="button" onClick={() => {
            setResult(null)
            setRetry(previous => previous + 1)
          }}>상세 다시 불러오기</button>
        </PageState>
      )}
    </TemplateEditorFrame>
  )
}

export default function TemplateEditor({ templateId, onBack, onSaved, onRequestDelete, notify }) {
  return templateId == null
    ? <TemplateForm onBack={onBack} onSaved={onSaved} notify={notify} />
    : <StoredTemplateEditor templateId={templateId} onBack={onBack} onSaved={onSaved}
        onRequestDelete={onRequestDelete} notify={notify} />
}

function TemplateForm({ templateId, draft, onBack, onSaved, onRequestDelete, notify }) {
  const editingStoredTemplate = templateId != null
  const storedParagraphMode = isParagraphTemplate(draft?.documentType)
  const [createId] = useState(() => {
    const storedIds = new Set(draft?.pages.flatMap(page => storedParagraphMode
      ? [page.id, ...page.paragraphs]
      : [page.id, ...page.blocks.map(block => block.id)]))
    let nextId = 4
    return () => {
      while (storedIds.has(nextId)) nextId += 1
      return nextId++
    }
  })
  const savingRequest = useRef(false)
  const [documentType, setDocumentType] = useState(draft?.documentType ?? 'RESUME')
  const [title, setTitle] = useState(draft?.title ?? '')
  const [fixedType, setFixedType] = useState()
  const [designRequested, setDesignRequested] = useState(false)
  const [candidates, setCandidates] = useState([])
  const [history, setHistory] = useState(() => ({
    past: [], current: draft && !storedParagraphMode ? draft.pages : [createFreeformPage(1)], future: [],
  }))
  const gridPages = history.current
  const [clipboard, setClipboard] = useState([])
  const [paragraphPages, setParagraphPages] = useState(storedParagraphMode
    ? draft.pages : [{ id: 2, paragraphs: [3] }])
  const [fieldErrors, setFieldErrors] = useState({})
  const [saving, setSaving] = useState(false)
  const paragraphMode = isParagraphTemplate(documentType)
  const pages = paragraphMode ? paragraphPages : gridPages
  const [writing, setWriting] = useState(draft?.writing)
  const snapshot = JSON.stringify([documentType, title, pages, writing])
  const [baseline] = useState(snapshot)
  useUnsavedChanges(snapshot !== baseline)
  const overlapsByPage = paragraphMode ? [] : gridPages.map(page => page.design ? new Set() : overlappingBlockIds(page.blocks))
  const hasOverlap = overlapsByPage.some(ids => ids.size > 0)
  const pageLabel = paragraphMode ? '문항' : '페이지'

  function clearFieldErrors() {
    setFieldErrors({})
  }

  function updatePages(update) {
    clearFieldErrors()
    if (paragraphMode) setParagraphPages(update)
    else setHistory(current => ({
      past: [...current.past.slice(-49), current.current], current: update(current.current), future: [],
    }))
  }

  function navigateHistory(redo) {
    if (saving || paragraphMode) return
    const { past, current, future } = history
    if (redo ? !future.length : !past.length) return
    clearFieldErrors()
    setHistory(redo
      ? { past: [...past, current], current: future[0], future: future.slice(1) }
      : { past: past.slice(0, -1), current: past.at(-1), future: [current, ...future] })
  }

  function historyShortcut(event) {
    if (paragraphMode || !(event.metaKey || event.ctrlKey) || event.target.closest('input,select,textarea,[contenteditable=true]')) return
    const key = event.key.toLowerCase()
    if (key !== 'z' && key !== 'y') return
    event.preventDefault()
    navigateHistory(key === 'y' || event.shiftKey)
  }

  function applyProposal(proposal) {
    const type = fixedType ?? proposal.candidates[0]
    const grid = restoreTemplateDraft({ document_type: 'RESUME', title: '', structure: proposal.structure })
    const nextPages = grid.pages.map(page => {
      const blocks = {}
      const items = page.blocks.map(block => {
        const id = createId()
        blocks[id] = page.design.blocks[block.id]
        return { ...block, id }
      })
      return { ...page, id: createId(), blocks: items, design: { ...page.design, blocks } }
    })
    setHistory({ past: [], current: nextPages, future: [] })
    const questions = nextPages.map(page => ({ id: createId(), paragraphs: page.blocks.map(() => createId()) }))
    setParagraphPages(questions)
    setCandidates(proposal.candidates)
    setDocumentType(type)
    if (!title.trim()) setTitle(templateDocumentTypes[type] + ' 템플릿')
    setWriting(proposalSettings(pages, isParagraphTemplate(type) ? questions : nextPages, writing, proposal.global))
    setClipboard([])
    clearFieldErrors()
  }

  function replacePage(page) {
    updatePages(current => current.map(item => item.id === page.id ? page : item))
  }

  function applyToAll(changes) {
    updatePages(current => current.map(page => patchDesign(convertGridPage(page), changes)))
  }

  function addPage() {
    const id = createId()
    const page = paragraphMode
      ? { id, paragraphs: [createId()] }
      : createFreeformPage(id, gridPages[0]?.design?.commonStyle)
    updatePages(current => [...current, page])
  }

  async function saveTemplate(event) {
    event.preventDefault()
    if (savingRequest.current || hasOverlap) return
    const { payload, fieldErrors: errors } = buildTemplateRequest(documentType, title, pages)
    if (writing) payload.writing_settings = templateScopes(pages, writing)
    if (designRequested && payload.writing_settings?.global?.references?.length) {
      payload.writing_settings.global = { ...payload.writing_settings.global, linkOnly: true }
    }
    setFieldErrors(errors)
    if (Object.keys(errors).length) return

    savingRequest.current = true
    setSaving(true)
    try {
      const endpoint = editingStoredTemplate ? `/api/templates/${templateId}` : '/api/templates'
      const response = await apiFetch(endpoint, {
        method: editingStoredTemplate ? 'PUT' : 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(payload),
      })
      const body = await response.json()
      const validResponse = editingStoredTemplate
        ? response.status === 200 && body?.response === null
        : response.ok && Number.isSafeInteger(body?.response?.template_id)
      if (!validResponse || body?.error !== null) {
        setFieldErrors(body?.field_errors ?? {})
        notify('error', body?.error_message || '템플릿을 저장하지 못했어요. 다시 시도해 주세요.')
        return
      }

      notify('success', '저장했어요.')
      onSaved(templateId ?? body.response.template_id)
    } catch {
      notify('error', '템플릿을 저장하지 못했어요. 다시 시도해 주세요.')
    } finally {
      savingRequest.current = false
      setSaving(false)
    }
  }

  return (
    <TemplateEditorFrame saving={saving} heading={editingStoredTemplate ? '템플릿 상세' : '템플릿 작성'} onBack={onBack}>
      <form className="ui-panel" onSubmit={saveTemplate} onKeyDown={historyShortcut} noValidate aria-busy={saving}>
        <fieldset disabled={saving}>
          <div className="template-basics">
            <div className="field">
              <label htmlFor="template-document-type">문서 유형</label>
              <select id="template-document-type" value={documentType} disabled={editingStoredTemplate}
                onChange={event => {
                  clearFieldErrors()
                  setFixedType(event.target.value)
                  setDocumentType(event.target.value)
                }} aria-invalid={Boolean(fieldErrors.documentType)}
              aria-describedby={fieldErrors.documentType ? 'template-type-error' : undefined}>
                {Object.entries(templateDocumentTypes).map(([code, label]) => <option key={code} value={code}>{label}</option>)}
              </select>
              <FieldError id="template-type-error" message={fieldErrors.documentType} />
            </div>
            <div className="field">
              <label htmlFor="template-title">템플릿 제목</label>
              <input id="template-title" value={title} required onChange={event => {
                clearFieldErrors()
                setTitle(event.target.value)
              }} aria-invalid={Boolean(fieldErrors.title)}
              aria-describedby={fieldErrors.title ? 'template-title-error' : undefined} />
              <FieldError id="template-title-error" message={fieldErrors.title} />
            </div>
          </div>
          <WritingScopes pages={pages} settings={writing} onChange={setWriting} />
          {!editingStoredTemplate && <ReferenceSuggestion global={writing?.defaults?.global} snapshot={snapshot}
            fixedType={fixedType} onRequest={() => setDesignRequested(true)} onApply={applyProposal} />}
          {!!candidates.length && <p>추천 유형 · {candidates.map(type => templateDocumentTypes[type]).join(' / ')}.
            위에서 문서 유형을 변경할 수 있어요.</p>}
          {!paragraphMode && (
            <div className="template-actions">
              <button type="button" disabled={!history.past.length} onClick={() => navigateHistory(false)}>실행 취소</button>
              <button type="button" disabled={!history.future.length} onClick={() => navigateHistory(true)}>다시 실행</button>
            </div>
          )}
          <div className="template-pages">
            {pages.map((page, index) => (
              <fieldset className="template-page" key={page.id}>
                <legend>{pageLabel} {index + 1}</legend>
                {paragraphMode
                  ? <ParagraphPageEditor page={page} createId={createId} updatePage={changes => updatePages(
                      current => current.map(item => item.id === page.id ? { ...item, ...changes } : item),
                    )} />
                  : page.design ? (
                      <>
                        {!page.blocks.length && <button type="button" onClick={() => replacePage({
                          id: page.id, orientation: page.orientation, blocks: [],
                        })}>격자 편집</button>}
                        <FreeformEditor page={page} portfolio={documentType === 'PORTFOLIO'} createId={createId} updatePage={replacePage}
                          clipboard={clipboard} onCopy={setClipboard} applyToAll={applyToAll} />
                      </>
                    ) : (
                      <>
                        <button type="button" onClick={() => replacePage(convertGridPage(page))}>자유 배치로 전환</button>
                        <GridPageEditor page={page} overlapIds={overlapsByPage[index]} createId={createId}
                          updatePage={changes => replacePage({ ...page, ...changes })} />
                      </>
                    )}
                <div className="template-actions">
                  <button type="button" disabled={index === 0}
                    onClick={() => updatePages(current => moveItem(current, index, -1))}
                    aria-label={`${pageLabel} ${index + 1} 위로 이동`}>↑</button>
                  <button type="button" disabled={index === pages.length - 1}
                    onClick={() => updatePages(current => moveItem(current, index, 1))}
                    aria-label={`${pageLabel} ${index + 1} 아래로 이동`}>↓</button>
                  <button type="button" className="button-danger-text"
                    onClick={() => updatePages(current => current.filter(item => item.id !== page.id))}>
                    {pageLabel} {index + 1} 삭제
                  </button>
                </div>
              </fieldset>
            ))}
            {Object.entries(fieldErrors).filter(([field]) => field !== 'title' && field !== 'documentType')
              .map(([field, message]) => <FieldError key={field} message={message} />)}
            <button type="button" onClick={addPage}>{pageLabel} 추가</button>
          </div>
          <div className="template-actions template-submit">
            {editingStoredTemplate && (
              <button type="button" className="button-danger-text" aria-haspopup="dialog"
                onClick={event => onRequestDelete(templateId, draft.title, event.currentTarget)}>템플릿 삭제</button>
            )}
            {hasOverlap && <FieldError message="겹친 블록을 옮기거나 크기를 조절한 뒤 저장해 주세요." />}
            <button className="button-large" type="submit" disabled={hasOverlap}>{saving ? '저장 중…' : '템플릿 저장'}</button>
          </div>
        </fieldset>
      </form>
    </TemplateEditorFrame>
  )
}

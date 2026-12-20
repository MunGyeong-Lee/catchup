import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { AiSettings, GuideGenerationActions } from './AiConnectionPanel.jsx'
import CareerLibraryHeader from './CareerLibraryHeader.jsx'
import { PageState, SectionMessage } from './UiFeedback.jsx'
import FreeformEditor from './FreeformEditor.jsx'
import { plainText } from './richText.js'
import { FreeformPage } from './FreeformPage.jsx'
import PortfolioReferences from './PortfolioReferences.jsx'
import RegenerationDialog from './RegenerationDialog.jsx'
import { regenerationOptions, ungeneratedAreas } from './regeneration.js'
import WritingSettings from './WritingSettings.jsx'
import { convertGridPage, patchDesign, updateBlocks } from './freeformLayout.js'
import DocumentHistory from './DocumentHistory.jsx'
import DocumentDownloadButton from './DocumentDownloadButton.jsx'
import GenerationStatusPanel from './GenerationStatusPanel.jsx'
import { createGenerationJobPoller } from './generationJobRequests.js'
import ListPagination from './ListPagination.jsx'
import SourceDetail from './SourceDetail.jsx'
import {
  buildGuideRequest, buildGuideUpdateRequest, fetchGuideDraft, fetchSourcePage, guideBodyKey, guideDraftKey,
  requestGuideGeneration, saveGuideBodies, saveGuideUpdate,
} from './careerRequests.js'
import { sourceTypeLabels } from './sourceTypeLabels.js'
import { isParagraphTemplate, restoreTemplateDraft, templateDocumentTypes } from './templateDraft.js'
import './GuideEditor.css'

async function fetchData(url, signal) {
  const response = await fetch(url, { signal, cache: 'no-store' })
  const body = await response.json()
  if (!response.ok || body.error !== null || !body.response) {
    throw new Error(body.error_message || '요청을 처리하지 못했어요.')
  }
  return body.response
}

async function fetchTemplateList(signal) {
  const pageUrl = pageNumber => `/api/templates?page_number=${pageNumber}&page_size=100`
  const first = await fetchData(pageUrl(1), signal)
  const templates = [...first.items]
  for (let pageNumber = 2; pageNumber <= first.totalPages; pageNumber += 1) {
    const page = await fetchData(pageUrl(pageNumber), signal)
    templates.push(...page.items)
  }
  return templates
}

function useLoad(loader, key) {
  const [attempt, setAttempt] = useState(0)
  const [result, setResult] = useState(null)
  useEffect(() => {
    if (key === null) return
    const controller = new AbortController()
    loader(key, controller.signal)
      .then(data => {
        if (!controller.signal.aborted) setResult({ key, attempt, data })
      })
      .catch(error => {
        if (!controller.signal.aborted) setResult({ key, attempt, error: error.message })
      })
    return () => controller.abort()
  }, [key, loader, attempt])
  return [result?.key === key && result.attempt === attempt ? result : null, () => setAttempt(value => value + 1)]
}

const minimumPreviewRowCount = 16

const loadTemplates = (_, signal) => fetchTemplateList(signal)
const loadTemplate = async (templateId, signal) => {
  const template = await fetchData(`/api/templates/${templateId}`, signal)
  if (template.template_id !== templateId) throw new Error('선택한 템플릿을 확인할 수 없어요.')
  const draft = restoreTemplateDraft(template)
  const isParagraph = isParagraphTemplate(draft.documentType)
  if (!draft.pages.length || draft.pages.some(page => !(isParagraph ? page.paragraphs.length : page.blocks.length))) {
    throw new Error('템플릿에 작성할 페이지와 블록 또는 문단이 없어요.')
  }
  return draft
}

function SourcePreview({ source, sourceTypes, onClose }) {
  const dialog = useRef(null)
  useEffect(() => {
    const preview = dialog.current
    preview.showModal()
    return () => preview.close()
  }, [])
  return (
    <dialog ref={dialog} className="guid-source-preview" aria-label={`${source.name} 소스 상세`}
      onCancel={event => { event.preventDefault(); onClose() }}>
      <SourceDetail sourceId={source.sourceId} sourceTypes={sourceTypes} onList={onClose} embedded />
    </dialog>
  )
}

function SourcePicker({ mode, sourceTypes, selected, onSelect }) {
  const styleMode = mode === 'writing'
  const [category, setCategory] = useState(styleMode ? 'WRITING_STYLE' : '')
  const [pageNumber, setPageNumber] = useState(1)
  const [preview, setPreview] = useState(null)
  const [result, retry] = useLoad(loadSources, `${category}:${pageNumber}`)
  const page = result?.data
  const selectedIds = selected.map(source => source.sourceId)

  return (
    <div className="guid-picker">
      {selected.length > 0 && (
        <ul className="guid-selected" aria-label="선택한 소스">
          {selected.map((source, index) => {
            const name = source.name ?? page?.items.find(item => item.sourceId === source.sourceId)?.name
              ?? `소스 ID ${source.sourceId}`
            return (
              <li key={`${source.sourceId}:${index}`}>
                <span>{name}</span>
                <button className="button-muted" type="button" onClick={() => onSelect(source)} aria-label={`선택한 ${name} 해제`}>×</button>
              </li>
            )
          })}
        </ul>
      )}
      {!styleMode && (
        <label className="guid-field">소스 유형
          <select value={category} onChange={event => { setCategory(event.target.value); setPageNumber(1) }}>
            <option value="">전체</option>
            {Object.entries(sourceTypeLabels).map(([type, label]) => <option value={type} key={type}>{label}</option>)}
          </select>
        </label>
      )}
      {!result && <p role="status">소스를 불러오는 중이에요.</p>}
      {result?.error && (
        <SectionMessage kind="danger">
          <div><p>소스를 불러오지 못했어요.</p><button type="button" onClick={retry}>다시 시도</button></div>
        </SectionMessage>
      )}
      {page && (
        page.items.length === 0 ? <p>선택할 소스가 없어요.</p> : (
          <ul className="guid-source-list" aria-label="등록 소스">
            {page.items.map(source => {
              const active = selectedIds.includes(source.sourceId)
              return (
                <li key={source.sourceId}>
                  <button className="guid-source-detail" type="button" onClick={() => setPreview(source)}
                    aria-label={`${source.name} 상세 보기`}>
                    {source.name}<small>{sourceTypeLabels[source.sourceType]}</small>
                  </button>
                  <button type="button" aria-pressed={active} aria-label={`${source.name} ${active ? '해제' : '선택'}`}
                    onClick={() => onSelect(source)}>{active ? '해제' : '선택'}</button>
                </li>
              )
            })}
          </ul>
        )
      )}
      {page?.totalPages > 1 && <ListPagination label="등록 소스 페이지" pageNumber={pageNumber}
        totalPages={page.totalPages} onChange={setPageNumber} />}
      {preview && <SourcePreview source={preview} sourceTypes={sourceTypes} onClose={() => setPreview(null)} />}
    </div>
  )
}

function loadSources(key, signal) {
  const [category, page] = key.split(':')
  return fetchSourcePage(Number(page), category, signal)
}

function TextArea({ label, value, onChange, inputRef }) {
  return (
    <label className="guid-field">{label}
      <textarea ref={inputRef} value={value ?? ''} rows={3} readOnly={!onChange}
        onChange={onChange ? event => onChange(event.target.value) : undefined} />
    </label>
  )
}

function MaterialsSettings({ settings, update, sourceTypes }) {
  const materialList = settings.materialList ?? []
  function toggleSource(source) {
    const selected = materialList.some(item => item.sourceId === source.sourceId)
    update({ materialList: selected
      ? materialList.filter(item => item.sourceId !== source.sourceId)
      : [...materialList, source] })
  }

  return (
    <fieldset className="guid-settings-group">
      <legend>소재</legend>
      <SourcePicker mode="materials" sourceTypes={sourceTypes} selected={materialList} onSelect={toggleSource} />
      <TextArea label="직접 입력 소재" value={settings.directMaterial}
        onChange={update && (directMaterial => update({ directMaterial }))} />
    </fieldset>
  )
}

function GridSettings({ settings, update, sourceTypes }) {
  const styleSources = settings.styleSource ? [settings.styleSource] : []
  return (
    <>
      <MaterialsSettings settings={settings} update={update} sourceTypes={sourceTypes} />
      <fieldset className="guid-settings-group">
        <legend>문체 및 어투</legend>
        <SourcePicker mode="writing" sourceTypes={sourceTypes} selected={styleSources}
          onSelect={source => update({ styleSource: settings.styleSource?.sourceId === source.sourceId ? null : source })} />
        <TextArea label="직접 입력 문체" value={settings.directStyle}
          onChange={update && (directStyle => update({ directStyle }))} />
      </fieldset>
      <TextArea label="작성 예시" value={settings.example} onChange={update && (example => update({ example }))} />
    </>
  )
}

function blockName(block) {
  return block.title || (block.type === 'IMAGE_PLACEHOLDER' ? '이미지 자리' : `블록 ${block.id}`)
}

function TemplatePreview({ page, paragraphMode, activeId, onSelect }) {
  if (paragraphMode) {
    return (
      <div className="guid-paper guid-paragraph-paper">
        <button type="button" aria-pressed={activeId === null} onClick={() => onSelect(null)}>문항</button>
        {page.paragraphs.map((id, index) => (
          <button key={id} type="button" aria-pressed={activeId === id} onClick={() => onSelect(id)}>
            문단 {index + 1}
          </button>
        ))}
      </div>
    )
  }

  // Use one weighted track per block boundary so large row numbers need no empty DOM rows.
  const rowBoundaryList = [...new Set([1, minimumPreviewRowCount + 1, ...page.blocks.flatMap(({ placement }) => [
    placement.row, placement.row + (placement.rowSpan ?? 1),
  ])])].sort((first, second) => first - second)
  const rowTrackList = rowBoundaryList.slice(1)
    .map((boundary, index) => `minmax(0, ${boundary - rowBoundaryList[index]}fr)`)
  const rowLine = row => rowBoundaryList.indexOf(row) + 1
  return (
    <div className={`guid-paper guid-grid-paper${page.orientation === 'LANDSCAPE' ? ' guid-paper-wide' : ''}`}
      style={{ gridTemplateRows: rowTrackList.join(' ') }}>
      {page.blocks.map(block => {
        const { row, rowSpan = 1, column, columnSpan } = block.placement
        return (
          <button key={block.id} type="button" aria-pressed={activeId === block.id} onClick={() => onSelect(block.id)}
            style={{ gridRow: `${rowLine(row)} / ${rowLine(row + rowSpan)}`, gridColumn: `${column} / span ${columnSpan}` }}>
            {blockName(block)}
          </button>
        )
      })}
    </div>
  )
}

function GuideDraft({
  templateId, template: initialTemplate, sourceTypes, onBusy, onSaved, onOpenGuide, savedGuide, documentId, onBack, onRequestDelete,
}) {
  const editing = documentId !== undefined
  const [showAiSettings, setShowAiSettings] = useState(false)
  const [template, setTemplate] = useState(initialTemplate)
  const [title, setTitle] = useState(initialTemplate.title)
  const [pageNumber, setPageNumber] = useState(1)
  const [activeId, setActiveId] = useState(null)
  const [pageEdits, setPageEdits] = useState(savedGuide?.pageEdits ?? {})
  const [submitting, setSubmitting] = useState(false)
  const [guidId, setGuidId] = useState(null)
  const [error, setError] = useState(null)
  const [fieldErrors, setFieldErrors] = useState({})
  const [baseline, setBaseline] = useState(() => editing
    ? guideDraftKey(initialTemplate, initialTemplate.title, savedGuide.pageEdits) : null)
  const [updateSaved, setUpdateSaved] = useState(false)
  const [refreshFailed, setRefreshFailed] = useState(false)
  const [confirmExit, setConfirmExit] = useState(false)
  const [savedBodies, setSavedBodies] = useState(savedGuide?.bodies ?? {})
  const [updatedAt, setUpdatedAt] = useState(savedGuide?.updatedAt)
  const [designEdits, setDesignEdits] = useState({})
  const [layoutHistory, setLayoutHistory] = useState({ undo: [], redo: [] })
  const [referenceCount, setReferenceCount] = useState(0)
  const [showRegeneration, setShowRegeneration] = useState(false)
  const [areaSelection, setAreaSelection] = useState({})
  const [clipboard, setClipboard] = useState([])
  const [media, setMedia] = useState(savedGuide)
  const [bodyEdits, setBodyEdits] = useState({})
  const bodyInput = useRef(null)
  const settingsPanel = useRef(null)
  const [jobId, setJobId] = useState(null)
  const [job, setJob] = useState(null)
  const [lookupError, setLookupError] = useState(null)
  const [generationRefresh, setGenerationRefresh] = useState(null)
  const [confirmReload, setConfirmReload] = useState(false)
  const [poller] = useState(() => createGenerationJobPoller({
    onStatus(status) {
      setJob(status)
      if (status.result?.application_status === 'APPLIED') setGenerationRefresh('pending')
    },
    onError: setLookupError,
  }))
  const [generating, setGenerating] = useState(false)
  const inFlight = useRef(false)
  const currentKey = editing ? guideDraftKey(template, title, pageEdits) : null
  const reloading = generationRefresh === 'discard'
  const editingDisabled = reloading || submitting || refreshFailed || guidId !== null
  const settingsDirty = editing && currentKey !== baseline
  const changedBodies = Object.values(bodyEdits)
  const designDirty = Object.keys(designEdits).length > 0
  const dirty = settingsDirty || changedBodies.length > 0 || designDirty
  const paragraphMode = isParagraphTemplate(template.documentType)
  const page = template.pages[pageNumber - 1]
  const pageSettings = pageEdits[pageNumber] ?? {}
  const block = paragraphMode ? null : page.blocks.find(item => item.id === activeId) ?? page.blocks[0]
  const blockId = block?.id
  const paragraphIndex = paragraphMode ? page.paragraphs.indexOf(activeId) : -1
  const paragraphPending = paragraphMode && paragraphIndex >= 0

  const target = paragraphPending ? { page_number: pageNumber, paragraph_id: activeId }
    : block?.type === 'TEXT' ? { page_number: pageNumber, block_id: blockId } : null
  const bodyKey = target && guideBodyKey(target)
  const portfolio = template.documentType === 'PORTFOLIO'
  const designMode = portfolio && template.pages.some(item => item.design)
  const designBrief = template.pages[0].design?.designBrief ?? ''
  const analysis = template.pages[0].design?.designAnalysis
  const needsPlan = designMode && template.pages.some(item => item.blocks.some(candidate =>
    candidate.type === 'TEXT' && item.design?.blocks[candidate.id]?.mode === 'AI'))
  const missingBrief = needsPlan && !designBrief.trim() && !referenceCount
  const blockDesign = page.design?.blocks[blockId]
  const regenerationChoices = regenerationOptions(template, savedBodies)
  const generatedPortfolio = regenerationChoices.blocks.length > 0
  const remainingAreas = ungeneratedAreas(blockDesign)
  const selectedAreas = remainingAreas.filter(area => areaSelection[bodyKey]?.includes(area.id))
  const initialAreas = selectedAreas.length ? selectedAreas : remainingAreas
  const generationTarget = !designMode ? target : !target || !initialAreas.length ? null
    : selectedAreas.length || generatedPortfolio ? { ...target, area_ids: initialAreas.map(area => area.id) } : target

  function applyGuideDetail(detail) {
    if (!detail?.updatedAt) throw new Error('Missing saved guide version')
    setAreaSelection({})
    setDesignEdits({})
    setLayoutHistory({ undo: [], redo: [] })
    setMedia(detail)
    setTemplate(detail.template)
    setTitle(detail.template.title)
    setPageEdits(detail.pageEdits)
    setPageNumber(current => Math.min(current, detail.template.pages.length))
    setSavedBodies(detail.bodies)
    setUpdatedAt(detail.updatedAt)
    setBaseline(guideDraftKey(detail.template, detail.template.title, detail.pageEdits))
    setRefreshFailed(false)
    setBodyEdits({})
  }

  useLayoutEffect(() => {
    if (!jobId) return
    poller.start(jobId)
    return poller.stop
  }, [jobId, poller])

  // Cancel a background read before edits or a save can supersede its snapshot.
  const unsaved = dirty || title !== template.title
  useLayoutEffect(() => {
    if (submitting || refreshFailed) return
    if (!reloading && (generationRefresh !== 'pending' || unsaved)) return
    const controller = new AbortController()
    fetchGuideDraft(documentId, controller.signal)
      .then(detail => {
        if (controller.signal.aborted || inFlight.current) return
        applyGuideDetail(detail)
        setGenerationRefresh(null)
        if (reloading) {
          setError(null)
          setFieldErrors({})
        }
      })
      .catch(() => {
        if (!controller.signal.aborted) setGenerationRefresh('failed')
      })
    return () => controller.abort()
  }, [documentId, generationRefresh, reloading, unsaved, submitting, refreshFailed])

  function layoutSnapshot() {
    return { pages: template.pages, edits: designEdits, pageNumber, bodyEdits }
  }

  function restoreLayout(direction) {
    const source = layoutHistory[direction]
    if (!source.length) return
    const target = direction === 'undo' ? 'redo' : 'undo'
    const previous = source.at(-1)
    setLayoutHistory({ [direction]: source.slice(0, -1), [target]: [...layoutHistory[target], layoutSnapshot()] })
    setTemplate({ ...template, pages: previous.pages })
    setDesignEdits(previous.edits)
    setBodyEdits(previous.bodyEdits)
    if (pageNumber !== previous.pageNumber) changePage(previous.pageNumber)
  }

  function layoutShortcut(event) {
    if (editingDisabled || !(event.ctrlKey || event.metaKey) || event.key.toLowerCase() !== 'z'
      || event.target.closest('input,textarea,select,[contenteditable=true]')) return
    event.preventDefault()
    restoreLayout(event.shiftKey ? 'redo' : 'undo')
  }

  function changeDesign(nextPage, commonChanges, editedId, targetPage = pageNumber) {
    setLayoutHistory({ undo: [...layoutHistory.undo.slice(-49), layoutSnapshot()], redo: [] })
    const edits = { ...designEdits }
    const pages = template.pages.map((original, index) => {
      if (!commonChanges && index !== targetPage - 1) return original
      const updated = commonChanges ? patchDesign(convertGridPage(original), commonChanges) : nextPage
      edits[index + 1] = { ...updated.design, orientation: updated.orientation }
      return updated
    })
    if (editedId != null) {
      const key = guideBodyKey({ page_number: pageNumber, block_id: editedId })
      const text = plainText(nextPage.design.blocks[editedId].content)
      const changes = { ...bodyEdits }
      if (savedBodies[key] === text) delete changes[key]
      else changes[key] = { page_number: pageNumber, block_id: editedId, content: text }
      setBodyEdits(changes)
    }
    setDesignEdits(edits)
    setTemplate({ ...template, pages })
    setUpdateSaved(false)
  }

  function renderGuideTable(item) {
    const table = media?.tables?.find(entry => entry.page_number === pageNumber && entry.block_id === item.id)
    if (table) return <table><tbody>{[table.header, ...table.rows].map((row, index) =>
      <tr key={index}>{row.map((cell, column) => <td key={column}>{cell}</td>)}</tr>)}</tbody></table>
  }

  function getGuideImage(id) {
    const image = media?.images?.find(entry => entry.page_number === pageNumber && entry.block_id === id)
    return image && `/api/documents/${documentId}/images/${image.image_id}`
  }

  function getGuideBody(id) {
    const key = guideBodyKey({ page_number: pageNumber, block_id: id })
    return bodyEdits[key]?.content ?? savedBodies[key]
  }

  const contents = page.design?.blocks[blockId]?.content ?? []
  const defaultBody = plainText(contents)
  const richBody = contents.some(item => item.type !== 'TEXT' || item.runs?.length) || contents.length > 1

  function updateBody(content) {
    if (page.design) {
      setLayoutHistory({ undo: [...layoutHistory.undo.slice(-49), layoutSnapshot()], redo: [] })
    }
    const edits = { ...bodyEdits }
    if (content === (savedBodies[bodyKey] ?? defaultBody)) delete edits[bodyKey]
    else edits[bodyKey] = { ...target, content }
    setBodyEdits(edits)
  }

  function changePage(nextPage) {
    setPageNumber(nextPage)
    setActiveId(null)
  }

  function editOverflowingBlock(page, block) {
    setPageNumber(page)
    setActiveId(block)
    requestAnimationFrame(() => {
      const field = bodyInput.current ?? settingsPanel.current
      field?.focus()
      field?.scrollIntoView({ block: 'center' })
    })
  }

  function updatePage(values) {
    setPageEdits(previous => ({
      ...previous,
      [pageNumber]: { ...previous[pageNumber], ...values },
    }))
  }

  function updateBlock(values) {
    const blocks = pageSettings.blocks ?? {}
    updatePage({ blocks: { ...blocks, [blockId]: { ...blocks[blockId], ...values } } })
  }

  function requestExit() {
    if (inFlight.current) return
    if (dirty) setConfirmExit(true)
    else onBack()
  }

  async function refreshSavedGuide() {
    try {
      applyGuideDetail(await fetchGuideDraft(documentId))
    } catch {
      setRefreshFailed(true)
    }
  }

  async function retryRefresh() {
    if (inFlight.current || !refreshFailed) return
    inFlight.current = true
    setSubmitting(true)
    try {
      await refreshSavedGuide()
    } finally {
      inFlight.current = false
      setSubmitting(false)
    }
  }

  async function saveChanges() {
    if (changedBodies.length || designDirty) {
      const savedAt = await saveGuideBodies(documentId, template.documentType, updatedAt, changedBodies, designEdits)
      setDesignEdits({})
      setLayoutHistory({ undo: [], redo: [] })
      setUpdatedAt(savedAt)
      const nextBodies = { ...savedBodies }
      for (const body of changedBodies) nextBodies[guideBodyKey(body)] = body.content
      setSavedBodies(nextBodies)
      setBodyEdits({})
    }
    if (settingsDirty) {
      const payload = buildGuideUpdateRequest(template, title, pageEdits)
      await saveGuideUpdate(documentId, payload)
      setTemplate(previous => ({ ...previous, title: payload.title }))
      setTitle(payload.title)
      setBaseline(currentKey)
    }
    setUpdateSaved(true)
  }

  async function submitGuide(scope, regeneration) {
    const generate = scope === 'ALL' || scope === 'SELECTED'
    if (inFlight.current || editingDisabled || (editing && !dirty && !generate && scope !== 'DOWNLOAD')) return
    if (scope === 'SELECTED' && !generationTarget && !regeneration) return
    if (generate && missingBrief && (!regeneration || scope === 'ALL')) {
      setError('문서 디자인 요청사항을 입력하거나 레퍼런스 파일을 추가해 주세요.')
      return
    }
    if (!title.trim()) {
      setError('가이드 제목을 입력해 주세요.')
      return
    }
    inFlight.current = true
    setSubmitting(true)
    onBusy?.(true)
    setError(null)
    setUpdateSaved(false)
    setFieldErrors({})
    const fallback = '가이드를 저장하지 못했어요. 다시 시도해 주세요.'
    try {
      if (editing) {
        if (dirty) await saveChanges()
        if (generate) {
          setGenerating(true)
          try {
            const acceptedId = await requestGuideGeneration(documentId, scope === 'SELECTED' ? generationTarget : null,
              regeneration)
            if (regeneration) setShowRegeneration(false)
            setJobId(acceptedId)
            setJob(null)
            setLookupError(null)
          } catch (requestError) {
            setError(requestError.message)
          }
        }
        if (settingsDirty) await refreshSavedGuide()
        return true
      }
      const response = await fetch('/api/documents', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ ...buildGuideRequest(templateId, template, title, pageEdits),
          ...(designDirty && { designs: designEdits }) }),
      })
      const body = await response.json()
      if (response.status !== 201 || body.error !== null || !Number.isSafeInteger(body.response?.guid_id)
        || body.response.guid_id < 1) {
        setError(body.error_message || fallback)
        setFieldErrors(body.field_errors ?? {})
        return
      }
      setGuidId(body.response.guid_id)
      onSaved(true)
    } catch (saveError) {
      setError(saveError.fieldErrors ? saveError.message : fallback)
      setFieldErrors(saveError.fieldErrors ?? {})
    } finally {
      inFlight.current = false
      setSubmitting(false)
      setGenerating(false)
      onBusy?.(false)
    }
  }

  const draft = (
    <form className="guid-draft ui-panel" onSubmit={event => {
      event.preventDefault()
      submitGuide(event.nativeEvent.submitter?.value)
    }}>
      <fieldset className="guid-draft-fields" disabled={editingDisabled}>
        <label className="guid-field guid-title">가이드 제목
          <input required value={title} onChange={event => setTitle(event.target.value)} />
        </label>
        {designMode && <section className="portfolio-brief" aria-label="문서 디자인">
          <h2>문서 디자인</h2>
          <label className="guid-field">디자인 요청사항
            <textarea rows={3} value={designBrief} placeholder="예) 남색 제목과 흰 배경을 사용하고 핵심 수치를 강조해 주세요."
              onChange={event => changeDesign(patchDesign(convertGridPage(template.pages[0]),
                { designBrief: event.target.value }), null, null, 1)} />
          </label>
          {editing && <PortfolioReferences documentId={documentId} disabled={editingDisabled} onCountChange={setReferenceCount} />}
          {editing ? <p>레퍼런스는 색상과 배치 분석에만 사용해요.</p>
            : <p>가이드를 저장하면 PDF나 이미지를 레퍼런스로 추가할 수 있어요.</p>}
          {missingBrief && <p>{generatedPortfolio ? '전체 재생성' : 'AI 자동 생성'}에는 문서 디자인 요청사항 또는 레퍼런스 파일이 필요해요.</p>}
          {!needsPlan && <p>모두 직접 작성으로 설정되어 있어요. AI로 작성할 블록은 최초 작성 방식을 변경해 주세요.</p>}
          {typeof analysis === 'string' && analysis && <details><summary>디자인 분석 결과</summary><p>{analysis}</p></details>}
        </section>}
        <div className={page.design && editing ? 'guid-workspace guid-layout' : 'guid-workspace'}>
          <section className="guid-preview" aria-label="템플릿 미리 보기" onKeyDown={layoutShortcut}>
            <h2>템플릿 미리 보기</h2>
            {editing && !paragraphMode && (page.design || layoutHistory.redo.length > 0) && (
              <div className="freeform-bar">
                <button type="button" disabled={!layoutHistory.undo.length} onClick={() => restoreLayout('undo')}>배치 실행 취소</button>
                <button type="button" disabled={!layoutHistory.redo.length} onClick={() => restoreLayout('redo')}>배치 다시 실행</button>
              </div>
            )}
            {editing && !paragraphMode && !page.design && <button type="button"
              onClick={() => changeDesign(convertGridPage(page))}>자유 배치로 전환</button>}
            {page.design && editing ? (
              <FreeformEditor key={pageNumber} page={page} fixedBlocks portfolio={portfolio} selectedBlockId={activeId ?? undefined}
                clipboard={clipboard} onCopy={setClipboard}
                updatePage={(next, editedId) => changeDesign(next, null, editedId)}
                applyToAll={patch => changeDesign(null, patch)} onSelect={setActiveId}
                getImage={getGuideImage} getBody={getGuideBody} renderTable={renderGuideTable} />
            ) : page.design ? (
              <FreeformPage page={page} selectedIds={[blockId]} onSelect={setActiveId} />
            ) : (
              <TemplatePreview page={page} paragraphMode={paragraphMode}
                activeId={paragraphMode ? activeId : blockId} onSelect={setActiveId} />
            )}
            {template.pages.length > 1 && (
              <ListPagination label="템플릿 미리 보기 페이지" pageNumber={pageNumber}
                totalPages={template.pages.length} onChange={changePage} />
            )}
          </section>
          <section className="guid-settings" aria-label="작성 설정" ref={settingsPanel} tabIndex={-1}>
            <h2>{paragraphMode ? (paragraphPending ? `문단 ${paragraphIndex + 1}` : '문항') : blockName(block)}</h2>
            {paragraphMode ? paragraphPending ? (
              <TextArea label={`문단 ${paragraphIndex + 1} 작성 가이드 및 주의사항`}
                value={pageSettings.paragraphs?.[activeId]}
                onChange={guidelines => updatePage({
                  paragraphs: { ...pageSettings.paragraphs, [activeId]: guidelines },
                })} />
            ) : (
              <>
                <TextArea label="문항" value={pageSettings.question}
                  onChange={question => updatePage({ question })} />
                <MaterialsSettings key={pageNumber} settings={pageSettings}
                  update={updatePage} sourceTypes={sourceTypes} />
                <TextArea label="문항 작성 가이드 및 주의사항" value={pageSettings.guidelines}
                  onChange={guidelines => updatePage({ guidelines })} />
              </>
            ) : (
              <GridSettings key={`${pageNumber}:${blockId}`} settings={pageSettings.blocks?.[blockId] ?? {}}
                update={updateBlock} sourceTypes={sourceTypes} />
            )}
            {designMode && blockDesign && target && !editing && <>
              <label className="guid-field">최초 작성 방식
                <select value={blockDesign.mode ?? 'MANUAL'} onChange={event =>
                  changeDesign(updateBlocks(page, [blockId], { mode: event.target.value }))}>
                  <option value="MANUAL">직접 작성</option><option value="AI">AI 자동 생성</option>
                </select>
              </label>
              <WritingSettings block={blockDesign} commonStyle={page.design.commonStyle} guide
                patch={values => changeDesign(updateBlocks(page, [blockId], values))} />
            </>}
            {editing && designMode && generationTarget && remainingAreas.length > 1 && (
              <fieldset className="guid-settings-group">
                <legend>선택 생성할 작성 영역</legend>
                <p>선택하지 않으면 이 블록의 미생성 영역을 모두 작성해요.</p>
                {remainingAreas.map(area => <label className="checkbox" key={area.id}>
                  <input type="checkbox" checked={selectedAreas.includes(area)} onChange={event => {
                    const ids = selectedAreas.map(item => item.id)
                    setAreaSelection({ ...areaSelection, [bodyKey]: event.target.checked
                      ? [...ids, area.id] : ids.filter(id => id !== area.id) })
                  }} /> {area.name}
                </label>)}
              </fieldset>
            )}
            {editing && target && !richBody && (
              <TextArea label="본문" inputRef={bodyInput} value={bodyEdits[bodyKey]?.content ?? savedBodies[bodyKey] ?? defaultBody} onChange={updateBody} />
            )}
          </section>
        </div>
      </fieldset>
      {generating && <SectionMessage>생성 요청을 보내고 있어요.</SectionMessage>}
      {error && (
        <SectionMessage kind="danger">
          <div>
            <p>{error}</p>
            {Object.values(fieldErrors).length > 0 &&
              <ul>{[...new Set(Object.values(fieldErrors))].map(message => <li key={message}>{message}</li>)}</ul>}
          </div>
        </SectionMessage>
      )}
      {jobId && <SectionMessage kind="success">마지막으로 접수된 생성 작업 ID {jobId}</SectionMessage>}
      {lookupError ? (
        <SectionMessage kind="danger">
          <p>{lookupError.message}</p>
          {lookupError.retryable && <button type="button" onClick={() => {
            setLookupError(null)
            poller.retry()
          }}>상태 조회 다시 시도</button>}
        </SectionMessage>
      ) : <GenerationStatusPanel job={job} />}
      {generationRefresh && !refreshFailed && !submitting && (
        !reloading && (unsaved || generationRefresh === 'failed') ? (
          <SectionMessage kind="warning">
            <p>{generationRefresh === 'failed'
              ? '서버에 반영된 가이드를 불러오지 못했어요.'
              : '서버에 초안이 반영됐어요. 저장하지 않은 입력이 있어 화면 갱신을 보류했어요.'}</p>
            <button type="button" onClick={() => unsaved ? setConfirmReload(true) : setGenerationRefresh('pending')}>
              다시 불러오기
            </button>
          </SectionMessage>
        ) : <SectionMessage>최신 가이드를 불러오고 있어요.</SectionMessage>
      )}
      {guidId !== null && <SectionMessage kind="success">가이드를 저장했어요. 가이드 ID {guidId}</SectionMessage>}
      {updateSaved && !dirty && !refreshFailed && !submitting &&
        <SectionMessage kind="success">가이드를 저장했어요.</SectionMessage>}
      {refreshFailed && (
        <SectionMessage kind="danger">
          <div>
            <p>가이드는 저장했지만 저장 결과를 다시 불러오지 못했어요. 다시 불러오면 편집과 생성을 계속할 수 있어요.</p>
            <button type="button" disabled={submitting} onClick={retryRefresh}>다시 불러오기</button>
          </div>
        </SectionMessage>
      )}
      {editing && <DocumentDownloadButton documentId={documentId} disabled={editingDisabled}
        title={title} pages={template.pages} pageNumber={pageNumber} bodyEdits={bodyEdits} designs={designDirty ? designEdits : undefined} dirty={dirty}
        activeId={activeId} paragraphMode={paragraphMode}
        onEditBlock={editOverflowingBlock} beforeDownload={() => submitGuide('DOWNLOAD')} />}
      <div className="guid-actions">
        {editing && <button className="button-danger-text" type="button" disabled={submitting}
          onClick={() => onRequestDelete(documentId, template.title)}>가이드 삭제</button>}
        {editing && <DocumentHistory documentId={documentId} updatedAt={updatedAt} dirty={dirty}
          disabled={editingDisabled || (jobId && !['FAILED', 'SUCCEEDED'].includes(job?.status))}
          onRestore={detail => {
            applyGuideDetail(detail)
            setActiveId(null)
            setUpdateSaved(true)
            setJobId(null)
            setJob(null)
            setLookupError(null)
            setGenerationRefresh(null)
            setError(null)
          }} />}
        {guidId !== null && <button type="button" onClick={() => onOpenGuide(guidId)}>저장한 가이드 열기</button>}
        <button className="button-large" type="submit" disabled={editingDisabled || (editing && !dirty)}>
          {submitting && !generating ? '저장 중…' : '가이드 저장'}
        </button>
        {editing && !showAiSettings && (!designMode || needsPlan) && (
          <GuideGenerationActions
            key={job?.status === 'FAILED' || job?.status === 'SUCCEEDED' ? job.job_id : 'current'}
            disabled={editingDisabled} target={generationTarget} onOpenSettings={() => setShowAiSettings(true)}
            generatedPortfolio={generatedPortfolio} missingBrief={missingBrief}
            onRegenerate={generatedPortfolio || regenerationChoices.body.length ? () => {
              setError(null)
              setShowRegeneration(true)
            } : undefined} />
        )}
      </div>
    </form>
  )

  if (!editing) return draft
  return (
    <GuideScreen title="저장된 가이드" closeLabel="가이드 상세 닫기" busy={submitting}
      onCloseSettings={showAiSettings ? () => setShowAiSettings(false) : null}
      onBack={requestExit}>
      <p>가이드 유형 {templateDocumentTypes[template.documentType]}</p>
      {draft}
      {showRegeneration && <RegenerationDialog options={regenerationChoices} submitting={submitting} error={error}
        missingBrief={missingBrief} onClearError={() => setError(null)} onCancel={() => setShowRegeneration(false)}
        onConfirm={request => submitGuide(request.scope, request)} />}
      {confirmReload && <DiscardGuideDialog discardLabel="입력 버리고 다시 불러오기"
        onKeepEditing={() => setConfirmReload(false)} onDiscard={() => {
          setConfirmReload(false)
          setGenerationRefresh('discard')
        }} />}
      {confirmExit && <DiscardGuideDialog onKeepEditing={() => setConfirmExit(false)} onDiscard={onBack} />}
    </GuideScreen>
  )
}

function DiscardGuideDialog({ onKeepEditing, onDiscard, discardLabel = '저장하지 않고 나가기' }) {
  const dialog = useRef(null)
  useEffect(() => {
    const element = dialog.current
    element.showModal()
    return () => element.close()
  }, [])

  return (
    <dialog ref={dialog} className="confirmation-dialog" aria-labelledby="guid-discard-title"
      onCancel={event => { event.preventDefault(); onKeepEditing() }}>
      <h2 id="guid-discard-title">저장하지 않은 변경사항이 있어요.</h2>
      <div className="confirmation-actions">
        <button className="button-primary" type="button" onClick={onKeepEditing}>계속 수정</button>
        <button className="button-danger" type="button" onClick={onDiscard}>{discardLabel}</button>
      </div>
    </dialog>
  )
}

function GuideScreen({ title, closeLabel, onBack, busy, onCloseSettings, children }) {
  const backButton = useRef(null)
  useEffect(() => {
    if (!onCloseSettings) backButton.current.focus()
  }, [onCloseSettings])

  return (
    <div className="career-library career-editor guid-editor">
      <CareerLibraryHeader />
      {onCloseSettings && <AiSettings onBack={onCloseSettings} />}
      <main className="guid-main" hidden={Boolean(onCloseSettings)}>
        <header className="editor-heading">
          <button ref={backButton} type="button" className="career-editor-back" disabled={busy} onClick={onBack}>
            ← {closeLabel}
          </button>
          <h1>{title}</h1>
        </header>
        {children}
      </main>
    </div>
  )
}

function SavedGuide({ guideId, onBack, sourceTypes, onRequestDelete }) {
  const [result, retry] = useLoad(fetchGuideDraft, guideId)

  if (result?.data) {
    return <GuideDraft onRequestDelete={onRequestDelete} documentId={guideId} template={result.data.template} savedGuide={result.data}
      sourceTypes={sourceTypes} onBack={onBack} />
  }

  return (
    <GuideScreen title="저장된 가이드" closeLabel="가이드 상세 닫기" onBack={onBack}>
      {!result && <PageState kind="loading" title="가이드를 불러오는 중이에요." />}
      {result?.data === null && <PageState kind="error" title="가이드를 찾을 수 없어요." />}
      {result?.error && (
        <PageState kind="error" title="가이드를 불러오지 못했어요.">
          <button type="button" onClick={retry}>다시 시도</button>
        </PageState>
      )}
    </GuideScreen>
  )
}

function NewGuide({ onBack, sourceTypes, onOpenGuide }) {
  const [documentType, setDocumentType] = useState('RESUME')
  const [templateId, setTemplateId] = useState(null)
  const [submitting, setSubmitting] = useState(false)
  const [saved, setSaved] = useState(false)
  const [templates, retryTemplates] = useLoad(loadTemplates, 'templates')
  const [detail, retryDetail] = useLoad(loadTemplate, templateId)
  const availableTemplates = templates?.data?.filter(template => template.document_type === documentType) ?? []
  const detailTemplate = detail?.data?.documentType === documentType ? detail.data : null

  return (
    <GuideScreen title="가이드 만들기" closeLabel="가이드 작성 닫기" onBack={onBack} busy={submitting}>
      <fieldset className="guid-template-fields ui-panel" disabled={submitting || saved}>
        <h2>템플릿 선택</h2>
        <label className="guid-field">가이드 유형
          <select value={documentType} onChange={event => { setDocumentType(event.target.value); setTemplateId(null) }}>
            {Object.entries(templateDocumentTypes).map(([type, label]) => <option key={type} value={type}>{label}</option>)}
          </select>
        </label>
        <label className="guid-field">템플릿
          <select value={templateId ?? ''} onChange={event => setTemplateId(Number(event.target.value) || null)}
            disabled={!availableTemplates.length}>
            <option value="">템플릿 선택</option>
            {availableTemplates.map(template => (
              <option key={template.template_id} value={template.template_id}>{template.title}</option>
            ))}
          </select>
        </label>
      </fieldset>
      {!templates && <SectionMessage>템플릿 목록을 불러오는 중이에요.</SectionMessage>}
      {templates?.error && (
        <SectionMessage kind="danger">
          <div><p>템플릿 목록을 불러오지 못했어요.</p><button type="button" onClick={retryTemplates}>다시 시도</button></div>
        </SectionMessage>
      )}
      {templates?.data && !availableTemplates.length && <p>이 유형의 템플릿이 없어요.</p>}
      {templateId !== null && !detail && <SectionMessage>템플릿을 불러오는 중이에요.</SectionMessage>}
      {detail?.error && <SectionMessage kind="danger">
        <div><p>{detail.error}</p><button type="button" onClick={retryDetail}>다시 시도</button></div>
      </SectionMessage>}
      {detail?.data && !detailTemplate && <SectionMessage kind="danger">가이드 유형과 템플릿의 유형이 달라요.</SectionMessage>}
      {detailTemplate && (
        <GuideDraft key={templateId} templateId={templateId} template={detailTemplate} sourceTypes={sourceTypes}
          onBusy={setSubmitting} onSaved={setSaved} onOpenGuide={onOpenGuide} />
      )}
    </GuideScreen>
  )
}

export default function GuideEditor({ guideId, onBack, sourceTypes, onOpenGuide, onRequestDelete }) {
  return guideId === null
    ? <NewGuide onBack={onBack} sourceTypes={sourceTypes} onOpenGuide={onOpenGuide} />
    : <SavedGuide onRequestDelete={onRequestDelete} guideId={guideId} onBack={onBack} sourceTypes={sourceTypes} />
}

import { companyGeneration, companyPositions } from './companyChange.js'
import GenerationLayoutOptions from './GenerationLayoutOptions.jsx'
import { applyCommonMaterials, createDocument, prepareDocument, starterTemplate } from './documentCreation.js'
import WritingPlan from './WritingPlan.jsx'
import { hasAnalyzedReferences, resolveField, writingMode } from './writingScopes.js'
import WritingScopes from './WritingScopes.jsx'
import { useUnsavedChanges } from './workspaceNavigation.js'
import { apiFetch } from './apiFetch.js'
import { useEffect, useMemo, useRef, useState } from 'react'
import { AiSettings, GuideGenerationActions } from './AiConnectionPanel.jsx'
import CareerLibraryHeader from './CareerLibraryHeader.jsx'
import { PageState, SectionMessage } from './UiFeedback.jsx'
import { ImageEditor } from './ImageEditor.jsx'
import { photoSource } from './photoTransform.js'
import FreeformEditor from './FreeformEditor.jsx'
import { plainText } from './richText.js'
import { FreeformPage } from './FreeformPage.jsx'
import PortfolioReferences from './PortfolioReferences.jsx'
import RegenerationDialog from './RegenerationDialog.jsx'
import { regenerationOptions, ungeneratedAreas, usesDesignPlan } from './regeneration.js'
import WritingSettings from './WritingSettings.jsx'
import { convertGridPage, patchDesign, updateBlocks } from './freeformLayout.js'
import DocumentHistory from './DocumentHistory.jsx'
import DocumentDownloadButton from './DocumentDownloadButton.jsx'
import ListPagination from './ListPagination.jsx'
import SourceDetail from './SourceDetail.jsx'
import {
  buildGuideUpdateRequest, fetchGuideDraft, fetchSourcePage, guideBodyKey, guideDraftKey,
  requestGuideGeneration, saveGuideBodies, saveGuideUpdate,
} from './careerRequests.js'
import { sourceTypeLabels } from './sourceTypeLabels.js'
import { isParagraphTemplate, restoreTemplateDraft, templateDocumentTypes } from './templateDraft.js'
import WritingPreferences from './WritingPreferences.jsx'
import './GuideEditor.css'

async function fetchData(url, signal) {
  const response = await apiFetch(url, { signal, cache: 'no-store' })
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

function SourcePicker({ mode, sourceTypes, selected, onSelect, omitCompanies = false }) {
  const companyMode = mode === 'company'
  const styleMode = mode === 'writing'
  const [category, setCategory] = useState(companyMode ? 'TARGET_COMPANY' : styleMode ? 'REFERENCE' : '')
  const [pageNumber, setPageNumber] = useState(1)
  const [preview, setPreview] = useState(null)
  const [result, retry] = useLoad(loadSources, `${category}:${pageNumber}`)
  const page = result?.data
  const availableSources = page?.items.filter(source => source.sourceType !== 'GUIDE'
    && (!omitCompanies || source.sourceType !== 'TARGET_COMPANY')
    && (!styleMode || source.referenceScopes?.includes('WRITING_STYLE')))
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
      {!styleMode && !companyMode && (
        <label className="guid-field">소스 유형
          <select value={category} onChange={event => { setCategory(event.target.value); setPageNumber(1) }}>
            <option value="">전체</option>
            {Object.entries(sourceTypeLabels).filter(([type]) => type !== 'GUIDE' && (!omitCompanies || type !== 'TARGET_COMPANY')).map(([type, label]) => <option value={type} key={type}>{label}</option>)}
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
        availableSources.length === 0 ? <p>{styleMode ? '이 페이지에 문체 및 어투를 지정한 레퍼런스가 없어요.' : '선택할 소스가 없어요.'}</p> : (
          <ul className="guid-source-list" aria-label="등록 소스">
            {availableSources.map(source => {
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

function JobRecommendations({ onAnalysis, companyId, blockTitle, materialList, excludedIds, onChoose, onExclude }) {
  const [analysis, setAnalysis] = useState(null)
  const analysisRequest = useRef(null)
  useEffect(() => () => analysisRequest.current?.abort(), [])
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')
  async function analyze() {
    setPending(true)
    setError('')
    setAnalysis(null)
    onAnalysis?.(null)
    const controller = new AbortController()
    analysisRequest.current = controller
    try {
      const response = await apiFetch('/api/documents/job-matches/' + companyId, {
        method: 'POST', body: new URLSearchParams({ blockTitle }), signal: controller.signal,
      })
      const result = await response.json()
      if (controller.signal.aborted) return
      if (!response.ok) {
        setError(result.error === 'AI_CONNECTION_NOT_REGISTERED' ? 'ChatGPT 연결이 없어요.'
          : response.status === 429 ? 'ChatGPT 사용 한도에 도달했어요.'
            : response.status === 400 ? '분석할 공고 내용을 입력해 주세요.' : '공고를 분석하지 못했어요.')
      } else {
        setAnalysis(result.response)
        onAnalysis?.(result.response)
      }
    } catch {
      setError('공고를 분석하지 못했어요.')
    } finally {
      setPending(false)
    }
  }
  return (
    <div className="guid-picker job-matches">
      <button type="button" disabled={pending} onClick={analyze}>
        {pending ? '공고 분석 중…' : error ? '공고 분석 다시 시도' : '공고 분석 및 소재 추천'}
      </button>
      {error && <p role="alert">{error} 직접 소재를 선택하거나 입력할 수 있어요.</p>}
      {analysis && <>
        <dl>
          {Object.entries({ required: '필수', preferred: '우대', roles: '직무', skills: '기술' }).map(([key, label]) =>
            <div key={key}><dt>{label}</dt><dd>{analysis.conditions[key].join(', ') || '공고에 명시되지 않음'}</dd></div>)}
        </dl>
        {!analysis.matchList.length
          ? <p>일치하는 소재가 없어요. 위 조건과 관련된 이력·경험·자격증이 필요해요.</p>
          : <p>일치도는 공고 핵심어 중 소스에서 확인한 비율이에요. 선택한 소재만 사용해요.</p>}
        {analysis.matchList.map(source => {
          const selected = materialList.some(item => item.sourceId === source.sourceId)
          const excluded = excludedIds.includes(source.sourceId)
          return <div className="job-match" key={source.sourceId}>
            <strong>{source.name} · #{source.sourceId}</strong>
            <p>일치도 {source.score}% · 공통 핵심어 {source.keywordList.join(', ')}</p>
            {selected && <span>선택됨</span>}
            {!selected && <button type="button" onClick={() => onChoose(source, true)}>
              {excluded ? '제외 취소 및 선택' : '추천 선택'}
            </button>}
            {excluded ? <span>추천에서 제외됨</span>
              : <button type="button" onClick={() => onExclude(source)}>추천 제외</button>}
          </div>
        })}
      </>}
    </div>
  )
}

function MaterialsSettings({ settings, update, sourceTypes, blockTitle = '' }) {
  const { materialList = [], company, recommendedIds = [], excludedIds = [] } = settings
  const [expanded, setExpanded] = useState(Boolean(company))
  function changeCompany(source) {
    update({
      company: company?.sourceId === source.sourceId ? null : source,
      materialList: settings.materialList?.filter(item => !recommendedIds.includes(item.sourceId)),
      recommendedIds: [], excludedIds: [],
    })
  }
  function excludeSource({ sourceId }) {
    update({
      materialList: materialList.filter(item => item.sourceId !== sourceId),
      recommendedIds: recommendedIds.filter(id => id !== sourceId),
      excludedIds: [...new Set([...excludedIds, sourceId])],
    })
  }
  function toggleSource(source, recommended = false) {
    const selected = materialList.some(item => item.sourceId === source.sourceId)
    if (selected && recommendedIds.includes(source.sourceId)) return excludeSource(source)
    update({
      materialList: selected ? materialList.filter(item => item.sourceId !== source.sourceId) : [...materialList, source],
      recommendedIds: recommended ? [...recommendedIds, source.sourceId] : recommendedIds,
      excludedIds: excludedIds.filter(id => id !== source.sourceId),
    })
  }

  return (
    <fieldset className="guid-settings-group">
      <legend>소재</legend>
      <p>선택한 이력·경험·자격증만 사실로 사용해요. 직접 입력과 나머지 자료는 표현만 참고하며 근거가 없는 항목은 생략해요.</p>
      <details open={expanded} onToggle={event => setExpanded(event.currentTarget.open)}>
        <summary>지원회사 공고로 소재 찾기</summary>
        {expanded && <SourcePicker mode="company" sourceTypes={sourceTypes}
          selected={company ? [company] : []} onSelect={changeCompany} />}
        {company && <p>회사를 바꾸면 이 소재 설정의 추천 선택과 제외가 초기화돼요. 직접 선택한 소재는 유지돼요.</p>}
        {excludedIds.length > 0 && <p>제외한 소스 {excludedIds.map(id => '#' + id).join(', ')}</p>}
        {company && <JobRecommendations key={company.sourceId + ':' + blockTitle} companyId={company.sourceId}
          blockTitle={blockTitle} materialList={materialList} excludedIds={excludedIds}
          onChoose={toggleSource} onExclude={excludeSource} />}
      </details>
      <SourcePicker mode="materials" key={Boolean(company)} omitCompanies={Boolean(company)} sourceTypes={sourceTypes} selected={materialList} onSelect={toggleSource} />
      <TextArea label="직접 입력 소재" value={settings.directMaterial}
        onChange={update && (directMaterial => update({ directMaterial }))} />
    </fieldset>
  )
}

function GridSettings({ settings, update, sourceTypes, blockTitle }) {
  const styleSources = settings.styleSource ? [settings.styleSource] : []
  return (
    <>
      <MaterialsSettings blockTitle={blockTitle} settings={settings} update={update} sourceTypes={sourceTypes} />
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

function GuideImageSettings({ page, blockId, sourceUrl, onApply }) {
  const [open, setOpen] = useState(false)
  const imagePage = convertGridPage(page)
  const design = imagePage.design.blocks[blockId]
  const hasImage = Boolean(photoSource(design.photo, sourceUrl))
  return (
    <fieldset className="guid-settings-group">
      <legend>이미지 파일</legend>
      <button type="button" onClick={() => setOpen(true)}>
        {hasImage ? '이미지 교체 및 편집' : '이미지 첨부'}
      </button>
      <small>PNG 또는 JPEG 파일을 선택하고 편집 후 적용해 주세요. 최대 5MB까지 첨부할 수 있어요.</small>
      {!page.design && <small>이미지를 적용하면 이 페이지가 자유 배치로 전환돼요.</small>}
      {open && <ImageEditor inline={false} design={design} sourceUrl={sourceUrl} onClose={() => setOpen(false)}
        onChange={photo => onApply(updateBlocks(imagePage, [blockId], { photo }))} />}
    </fieldset>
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

const loadCompany = (id, signal) => fetchData(`/api/sources/${id}`, signal)

function CompanyOption({ id }) {
  const [result] = useLoad(loadCompany, id)
  return <option value={String(id)}>{id ? (result?.data?.name ?? '회사') + ' · #' + id : '연결 없음'}</option>
}

function CompanyChange({ options, edits, sourceTypes, submitting, onClose, onApply }) {
  const dialog = useRef(null)
  const [mode, setMode] = useState('')
  const [previous, setPrevious] = useState('')
  const [company, setCompany] = useState(null)
  const [analysis, setAnalysis] = useState(null)
  const [accepted, setAccepted] = useState([])
  const [excluded, setExcluded] = useState([])
  const [keys, setKeys] = useState([])
  const choices = companyPositions(options, edits, mode)
  const companies = [...new Set(choices.map(item => item.companyId))]
  const related = choices.filter(item => String(item.companyId) === previous)
  const unlocked = related.filter(item => keys.includes(item.key))
  const canApply = mode && company && unlocked.length && String(company.sourceId) !== previous
  const canGenerate = canApply && analysis?.companyId === company.sourceId && accepted.length && !options.missingPlan
  useEffect(() => {
    const node = dialog.current
    node.showModal()
    return () => node.close()
  }, [])

  function review(result) {
    setAccepted([])
    setExcluded([])
    setAnalysis(result)
  }

  function resetCompany(value) {
    setPrevious(value)
    setCompany(null)
    review(null)
    setKeys([])
  }

  function apply(generate) {
    onApply({ previousCompanyId: related[0].companyId, companyId: company.sourceId,
      positions: [...new Set(unlocked.map(item => item.position))],
      accepted: accepted.map(item => item.sourceId), excluded },
    generate ? updatedAt => companyGeneration(mode, unlocked, analysis.conditions, updatedAt) : null)
  }

  return <dialog className="regeneration" ref={dialog} aria-labelledby="change-title"
    onCancel={event => { event.preventDefault(); if (!submitting) onClose() }}>
    <h2 id="change-title">사본 지원회사 변경</h2>
    <fieldset disabled={submitting} className="company-change">
      <legend>기존 디자인 보존</legend>
      <div className="regeneration-modes">
        {Object.entries({ BODY: '보존 · 본문만 변경', BLOCKS: '선택 블록 디자인도 변경' }).map(([value, label]) =>
          <label key={value}><input type="radio" name="copy-design" checked={mode === value}
            disabled={value === 'BLOCKS' && !options.blocks.length}
            onChange={() => { setMode(value); resetCompany('') }} />{label}</label>)}
      </div>
      {!options.blocks.length && <p>AI 디자인 블록이 없는 문서는 본문만 변경할 수 있어요.</p>}
      {mode && <>
        <label className="guid-field">변경할 기존 지원회사
          <select value={previous} onChange={event => resetCompany(event.target.value)}>
            <option value="">회사 선택</option>
            {companies.map(id => <CompanyOption key={String(id)} id={id} />)}
          </select>
        </label>
        {!choices.length && <p>다시 쓸 수 있는 본문이 없어요. 작성 가이드에서 직접 편집하세요.</p>}
        {previous && <>
          <strong>새 지원회사</strong>
          <SourcePicker mode="company" sourceTypes={sourceTypes} selected={company ? [company] : []}
            onSelect={source => { setCompany(source.sourceId === company?.sourceId ? null : source); review(null); setKeys([]) }} />
          {company && (String(company.sourceId) === previous ? <p>다른 회사를 선택하세요.</p> :
            <JobRecommendations key={company.sourceId} companyId={company.sourceId} blockTitle=""
              onAnalysis={result => review(result && { ...result, companyId: company.sourceId })} materialList={accepted} excludedIds={excluded}
              onChoose={source => {
                setAccepted([...accepted, source])
                setExcluded(excluded.filter(id => id !== source.sourceId))
              }}
              onExclude={source => {
                setAccepted(accepted.filter(item => item.sourceId !== source.sourceId))
                setExcluded([...excluded, source.sourceId])
              }} />)}
          <strong>변경 위치 · {unlocked.length}곳 잠금 해제</strong>
          <p>체크한 위치의 직접 편집 내용도 바뀔 수 있어요. 자기소개서는 문항 안에서 소재를 공유해요.</p>
          <div className="regeneration-targets">{related.map(item =>
            <label key={item.key} className="regeneration-target">
              <input type="checkbox" checked={keys.includes(item.key)} onChange={event =>
                setKeys(event.target.checked ? [...keys, item.key] : keys.filter(key => key !== item.key))} />
              <span>{item.label}{item.previous.length > 0 && ' · 기존 추천 #' + item.previous.join(', #')}</span>
            </label>)}</div>
          <p className="regeneration-warning">저장하면 문서 전체의 계획 흐름과 선택한 위치의 작성 방향을 초기화해요.
            기존 수동 소재와 문체·분량은 유지하고, 새 근거로는 이번에 수락한 추천만 사용해요.</p>
          {options.missingPlan && <p>공통 디자인 계획이 없어 회사 변경만 저장할 수 있어요.</p>}
        </>}
      </>}
      <div className="regeneration-actions">
        <button type="button" onClick={onClose}>취소</button>
        <button type="button" disabled={!canApply} onClick={() => apply(false)}>회사 변경만 저장</button>
        <button className="button-primary" type="button" disabled={!canGenerate}
          onClick={() => apply(true)}>적용하고 선택 위치 재생성</button>
      </div>
    </fieldset>
  </dialog>
}

function GuideDraft({
  notify, templateId, template: initialTemplate, sourceTypes, onBusy, onOpenGuide, savedGuide, documentId, onBack, onRequestDelete,
  onJobAccepted, reviewPlan, onReviewClosed, creation,
}) {
  const editing = documentId !== undefined
  const [showAiSettings, setShowAiSettings] = useState(false)
  const [draftTemplate, setTemplate] = useState(() => creation?.global ? {
    ...initialTemplate, writing: { ...initialTemplate.writing, overrides: { global: creation.global } },
  } : initialTemplate)
  const template = editing ? draftTemplate : { ...draftTemplate,
    writing: { ...draftTemplate.writing, personal: creation.preferences.personal } }
  function changeWriting(writing) {
    if (!editing) creation.setGlobal(writing.overrides?.global)
    setTemplate({ ...template, writing })
  }
  const [savedTitle, setSavedTitle] = useState(initialTemplate.title)
  const [layoutOptions, setLayoutOptions] = useState({})
  const [draftDesign, setDraftDesign] = useState({})
  const [advanced, setAdvanced] = useState(false)
  const [visitedAdvanced, setVisitedAdvanced] = useState(false)
  const [visitedMaterials, setVisitedMaterials] = useState(false)
  const title = editing ? savedTitle : creation.title ?? initialTemplate.title
  const setTitle = editing ? setSavedTitle : creation.setTitle
  const [pageNumber, setPageNumber] = useState(1)
  const [selectedIds, setSelectedIds] = useState(null)
  const activeId = selectedIds?.[0] ?? null
  function setActiveId(id) {
    setSelectedIds(id == null ? null : [id])
  }
  const [localEdits, setPageEdits] = useState(savedGuide?.pageEdits ?? {})
  const pageEdits = editing ? localEdits : applyCommonMaterials(template, creation.common, localEdits)
  const [submitting, setSubmitting] = useState(false)
  const [error, setError] = useState(null)
  const [fieldErrors, setFieldErrors] = useState({})
  const [baseline, setBaseline] = useState(() => editing
    ? guideDraftKey(initialTemplate, initialTemplate.title, savedGuide.pageEdits) : null)
  const [refreshFailed, setRefreshFailed] = useState(false)
  const [savedBodies, setSavedBodies] = useState(savedGuide?.bodies ?? {})
  const [updatedAt, setUpdatedAt] = useState(savedGuide?.updatedAt)
  const [designEdits, setDesignEdits] = useState({})
  const [layoutHistory, setLayoutHistory] = useState({ undo: [], redo: [] })
  const [referenceCount, setReferenceCount] = useState(0)
  const [reviewFactId, setReviewFactId] = useState(null)
  const [changingCompany, setChangingCompany] = useState(false)
  const [showRegeneration, setShowRegeneration] = useState(false)
  const [areaSelection, setAreaSelection] = useState({})
  const [clipboard, setClipboard] = useState([])
  const [media, setMedia] = useState(savedGuide)
  const [bodyEdits, setBodyEdits] = useState({})
  const bodyInput = useRef(null)
  const settingsPanel = useRef(null)
  const [generating, setGenerating] = useState(false)
  const inFlight = useRef(false)
  const creationRequest = useRef(null)
  useEffect(() => () => creationRequest.current?.abort(), [])
  const currentKey = editing ? guideDraftKey(template, title, pageEdits) : null
  const editingDisabled = submitting || refreshFailed || creation?.savingPreferences
  const settingsDirty = editing && currentKey !== baseline
  const changedBodies = Object.values(bodyEdits)
  const designDirty = Object.keys(designEdits).length > 0
  const dirty = settingsDirty || changedBodies.length > 0 || designDirty
  useUnsavedChanges(editing ? dirty : creation.changed || submitting || designDirty
    || Object.values(draftDesign).some(Boolean) || Object.keys(localEdits).length > 0 || draftTemplate !== initialTemplate)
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
  const hasLayout = template.pages.some(item => item.design)
  const designMode = usesDesignPlan(template, referenceCount)
  const needsLayout = !hasLayout && referenceCount > 0
  const designBrief = template.pages[0].design?.designBrief ?? ''
  const analysis = template.pages[0].design?.designAnalysis
  const needsPlan = designMode && template.pages.some(item => item.blocks.some(candidate =>
    candidate.type === 'TEXT' && writingMode(template.writing, candidate.id, item.design?.blocks[candidate.id]) === 'AI'))
  const hasDesignDirection = designMode && template.pages.some(item => item.blocks.some(candidate =>
    resolveField(template.writing, 'b' + candidate.id, 'design').value?.trim()))
  const missingBrief = needsPlan && !designBrief.trim() && !referenceCount && !hasDesignDirection && !hasAnalyzedReferences(template)
  const layout = page.design?.blocks[blockId]
  const blockDesign = layout && { ...layout, mode: writingMode(template.writing, blockId, layout) }
  const activeKey = paragraphMode ? `p${page.id}_${activeId}` : 'b' + blockId
  const manual = resolveField(template.writing, activeKey, 'ai').value === false
  const regenerationChoices = regenerationOptions(template, savedBodies, designMode)
  const generatedPortfolio = regenerationChoices.blocks.length > 0
  const remainingAreas = ungeneratedAreas(blockDesign)
  const selectedAreas = remainingAreas.filter(area => areaSelection[bodyKey]?.includes(area.id))
  const initialAreas = selectedAreas.length ? selectedAreas : remainingAreas
  const generationTarget = manual ? null : !designMode ? target : !target || !initialAreas.length ? null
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
  }

  function changeWritingMode(mode) {
    changeDesign(updateBlocks(page, [blockId], { mode }))
    const overrides = template.writing?.overrides ?? {}
    setTemplate(previous => ({ ...previous, writing: { ...previous.writing,
      overrides: { ...overrides, [activeKey]: { ...overrides[activeKey], ai: mode === 'AI' } },
    } }))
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
    const blocks = localEdits[pageNumber]?.blocks ?? {}
    updatePage({ blocks: { ...blocks, [blockId]: { ...blocks[blockId], ...values } } })
  }

  function requestExit() {
    if (inFlight.current) return
    onBack()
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
  }

  async function approveFact(sourceId, sourceUpdatedAt) {
    if (inFlight.current || dirty || editingDisabled) return
    inFlight.current = true
    setSubmitting(true)
    setError(null)
    try {
      const query = new URLSearchParams({ updated_at: updatedAt, source_updated_at: sourceUpdatedAt })
      const response = await apiFetch(`/api/documents/${documentId}/facts/${sourceId}?${query}`, { method: 'PUT' })
      if (!response.ok) throw new Error('소스 또는 문서가 변경됐어요. 다시 확인해 주세요.')
      notify('success', '선택한 소스를 반영했어요. 기존 본문은 그대로예요.')
    } catch (failure) {
      notify('error', failure.message)
    } finally {
      setReviewFactId(null)
      await refreshSavedGuide()
      inFlight.current = false
      setSubmitting(false)
    }
  }

  async function changeCompany(change, generation) {
    if (inFlight.current || dirty || editingDisabled) return
    inFlight.current = true
    setSubmitting(true)
    setError(null)
    try {
      const response = await apiFetch(`/api/documents/${documentId}/company`, {
        method: 'PUT', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ ...change, updatedAt }),
      })
      const payload = await response.json()
      if (!response.ok) {
        if (payload.error === 'COPY_SOURCE_CHANGED') await refreshSavedGuide()
        throw new Error(payload.error_message || '회사 또는 문서가 변경되었어요. 다시 열어 확인해 주세요.')
      }
      const saved = payload.response
      await refreshSavedGuide()
      if (generation) {
        const jobId = await requestGuideGeneration(documentId, null, generation(saved.updated_at))
        onJobAccepted(jobId, title)
      } else notify('success', '사본의 지원회사를 변경했어요.')
    } catch (failure) {
      const message = failure.message + ' 사본에서 직접 편집하거나 다시 시도할 수 있어요.'
      setError(message)
      notify('error', message)
    } finally {
      inFlight.current = false
      setChangingCompany(false)
      setSubmitting(false)
    }
  }

  async function submitGuide(scope, regeneration) {
    const generate = scope === 'ALL' || scope === 'SELECTED'
    if (inFlight.current || editingDisabled || (editing && !dirty && !generate && scope !== 'DOWNLOAD')) return
    if (scope === 'SELECTED' && !generationTarget && !regeneration) return
    if (generate && missingBrief && (!regeneration || scope === 'ALL')) {
      setError('문서 디자인 요청사항을 입력하거나 레퍼런스 파일을 추가해 주세요.')
      return
    }
    if (editing && !title.trim()) {
      setError('가이드 제목을 입력해 주세요.')
      return
    }
    inFlight.current = true
    setSubmitting(true)
    onBusy?.(true)
    setError(null)
    setFieldErrors({})
    const fallback = '가이드를 저장하지 못했어요. 다시 시도해 주세요.'
    try {
      if (editing) {
        if (dirty) {
          await saveChanges()
          if (!generate && scope !== 'DOWNLOAD') notify('success', '저장했어요.')
          await refreshSavedGuide()
        }
        if (generate) {
          const latest = template.writing && await fetchGuideDraft(documentId)
          const detached = latest?.template.writing?.detached
          if (detached?.length && !window.confirm(`${detached.join(', ')} 연결이 해제되었습니다. 제외하고 재생성할까요?`)) return
          setGenerating(true)
          try {
            const acceptedId = await requestGuideGeneration(documentId, scope === 'SELECTED' ? generationTarget : null,
              regeneration, !regeneration && designMode ? layoutOptions : {})
            setLayoutOptions({})
            if (regeneration) setShowRegeneration(false)
            onJobAccepted(acceptedId, title.trim())
          } catch (requestError) {
            if (requestError.reviewFacts) {
              setShowRegeneration(false)
              await refreshSavedGuide()
              notify('error', requestError.message)
            }
            setError(requestError.message)
          }
        }
        return true
      }
      const controller = new AbortController()
      creationRequest.current = controller
      const documentTitle = title.trim() || initialTemplate.title
      const id = await createDocument({ preferenceRevision: creation.preferences.revision, templateId, template,
        draftDesign: { ...draftDesign, design_brief: template.writing?.overrides?.global?.design },
        title: documentTitle, edits: pageEdits,
        designs: designDirty ? designEdits : undefined, mode: scope, automatic: creation.automatic, signal: controller.signal })
      if (controller.signal.aborted) return
      if (scope === 'MANUAL') {
        onOpenGuide(id)
        notify('success', '저장했어요.')
        return
      }
      try {
        const { plan, jobId } = await prepareDocument(id, scope, controller.signal,
          !paragraphMode && (!templateId || designMode) ? layoutOptions : {})
        if (controller.signal.aborted) return
        if (jobId) onJobAccepted(jobId, documentTitle)
        else onOpenGuide(id, null, plan)
      } catch (reason) {
        if (controller.signal.aborted) return
        onOpenGuide(id)
        notify('error', '문서를 저장했어요. ' + reason.message + ' 저장한 문서에서 다시 시도해 주세요.')
      }
    } catch (saveError) {
      if (creationRequest.current?.signal.aborted) return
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
    <form className={editing ? 'guid-draft ui-panel' : 'guid-draft ui-panel document-create'} onSubmit={event => {
      event.preventDefault()
      submitGuide(event.nativeEvent.submitter?.value)
    }}>
      <fieldset className="guid-draft-fields" disabled={editingDisabled}>
        {!editing && <>
          {Object.keys(creation.preferences.personal).length > 0 && <div className="document-materials">
            <strong>전체 작성 설정 · 위치별 적용 결과는 레퍼런스와 작성 설정에서 확인하세요.</strong>
            {[['tone', '문체'], ['design', '디자인'], ['rules', '작성 방향'], ['exclusions', '제외 표현'],
              ['references', '레퍼런스']].map(([field, label]) => {
              const { origin, value } = resolveField(template.writing, 'global', field)
              const text = Array.isArray(value) ? value.map(id => '#' + id).join(', ') : value
              return <p key={field}>{label} · {origin}{value != null && ' · ' + (text || '사용 안 함')}</p>
            })}
          </div>}
          <TextArea label="작성 요청 (선택)" value={template.writing?.overrides?.global?.rules}
            onChange={rules => {
              const overrides = template.writing?.overrides
              changeWriting({ ...template.writing, overrides: { ...overrides,
                global: { ...overrides?.global, rules } } })
            }} />
          <div className="document-materials">
            <label className="checkbox">
              <input type="checkbox" checked={creation.automatic}
                onChange={event => creation.setAutomatic(event.target.checked)} />
              빈 위치에 내 사실 소재 자동 추천
            </label>
            <small>바로 생성과 계획 검토에서 내 이력·경험·자격증 중 문서와 항목에 맞는 최근 자료를 위치당 최대 3개까지
              사용해요. 지원회사가 있으면 공고와 일치한 자료만 추천해요. 직접 고른 소재가 우선하며 계획에서 변경하거나 제외할 수 있어요.</small>
          </div>
          <details className="document-materials" onToggle={() => setVisitedMaterials(true)}>
            <summary>지원회사와 소재 선택{creation.common.company && ' · ' + creation.common.company.name}</summary>
            {visitedMaterials && <MaterialsSettings settings={creation.common} update={creation.updateCommon} sourceTypes={sourceTypes} />}
          </details>
        </>}
        <label className="guid-field guid-title">{editing ? '가이드 제목' : '문서 제목'}
          <input required={editing} value={title} onChange={event => setTitle(event.target.value)} />
        </label>
        {media?.changedFacts && Object.keys(media.changedFacts).length > 0 && <section className="document-materials">
          <strong>변경된 사실 소스 검토</strong>
          <p>반영 전에는 이 소스를 사용하는 계획과 생성을 멈춰요. 반영해도 기존 본문은 자동으로 바뀌지 않아요.</p>
          {Object.keys(media.changedFacts).map(id => <button type="button" key={id} disabled={dirty || editingDisabled}
            onClick={() => setReviewFactId(id)}>소스 #{id} 변경 확인</button>)}
          {reviewFactId && media.changedFacts[reviewFactId] && <SourceDetail key={reviewFactId} embedded
            sourceId={reviewFactId} sourceTypes={sourceTypes} onList={() => setReviewFactId(null)} onApproveFact={approveFact} />}
        </section>}
        {savedGuide?.documentCopy && <button type="button" disabled={dirty || editingDisabled}
          onClick={() => setChangingCompany(true)}>사본 지원회사 변경</button>}
        {editing && <WritingPlan initialPlan={reviewPlan} onReviewClosed={onReviewClosed} documentId={documentId} updatedAt={updatedAt} disabled={dirty || editingDisabled}
          onSaved={async () => { await refreshSavedGuide(); notify('success', '작성 계획을 저장했어요.') }} />}
        <WritingScopes documentMode pageEdits={pageEdits} pages={template.pages} settings={template.writing}
          onChange={changeWriting} />
        {!editing && <button type="button" aria-expanded={advanced}
          onClick={() => { setVisitedAdvanced(true); setAdvanced(!advanced) }}>고급 설정</button>}
        {(editing || visitedAdvanced) && <div hidden={!editing && !advanced}>
        {!paragraphMode && <section className="portfolio-brief" aria-label="문서 디자인">
          <h2>{editing ? '디자인 편집' : '문서 디자인'}</h2>
          {!editing && !templateId && <>
            <label className="guid-field">디자인 요청사항
              <textarea rows={3} value={template.writing?.overrides?.global?.design ?? ''}
                onChange={event => {
                  const design = event.target.value
                  const overrides = template.writing?.overrides
                  changeWriting({ ...template.writing, overrides: { ...overrides,
                    global: { ...overrides?.global, design } } })
                }} />
            </label>
            <label className="checkbox"><input type="checkbox" checked={!!draftDesign.two_columns}
              onChange={event => setDraftDesign({ ...draftDesign, two_columns: event.target.checked })} />
              AI 초안의 블록을 두 열로 배치</label>
            <label className="checkbox"><input type="checkbox" checked={!!draftDesign.repeat_projects}
              onChange={event => setDraftDesign({ ...draftDesign, repeat_projects: event.target.checked })} />
              프로젝트 항목이 있으면 경험별로 블록 추가</label>
          </>}
          {((!editing && !templateId) || designMode) &&
          <GenerationLayoutOptions value={layoutOptions} onChange={setLayoutOptions} />}
        {hasLayout && <label className="guid-field">디자인 요청사항
            <textarea rows={3} value={designBrief} placeholder="예) 남색 제목과 흰 배경을 사용하고 핵심 수치를 강조해 주세요."
              onChange={event => changeDesign(patchDesign(convertGridPage(template.pages[0]),
                { designBrief: event.target.value }), null, null, 1)} />
          </label>}
          {editing && <PortfolioReferences documentId={documentId} disabled={editingDisabled} onCountChange={setReferenceCount} />}
          {editing ? <p>여기에 첨부한 파일은 색상과 배치 분석에만 사용해요.</p>
            : <p>가이드를 저장하면 PDF나 이미지를 레퍼런스로 추가할 수 있어요.</p>}
          {missingBrief && <p>{generatedPortfolio ? '전체 재생성' : 'AI 자동 생성'}에는 문서 디자인 요청사항 또는 레퍼런스 파일이 필요해요.</p>}
          {needsLayout && <p>레퍼런스를 AI 디자인에 반영하려면 자유 배치로 전환하고 AI 자동 생성 블록을 지정해 주세요.</p>}
          {designMode && !needsPlan && <p>모두 직접 작성으로 설정되어 있어요. AI로 작성할 블록은 최초 작성 방식을 변경해 주세요.</p>}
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
              <FreeformEditor key={pageNumber} page={page} fixedBlocks portfolio={designMode} selectedBlockIds={selectedIds ?? [blockId]}
                clipboard={clipboard} onCopy={setClipboard}
                updatePage={(next, editedId) => changeDesign(next, null, editedId)}
                applyToAll={patch => changeDesign(null, patch)} onSelectBlocks={setSelectedIds}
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
            {block?.type === 'IMAGE_PLACEHOLDER' && (!selectedIds || selectedIds.length === 1) && (
              <GuideImageSettings key={'image:' + pageNumber + ':' + blockId} page={page} blockId={blockId}
                sourceUrl={getGuideImage(blockId)} onApply={changeDesign} />
            )}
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
                <MaterialsSettings blockTitle={pageSettings.question} key={pageNumber} settings={pageSettings}
                  update={updatePage} sourceTypes={sourceTypes} />
                <TextArea label="문항 작성 가이드 및 주의사항" value={pageSettings.guidelines}
                  onChange={guidelines => updatePage({ guidelines })} />
              </>
            ) : (
              <GridSettings blockTitle={blockName(block)} key={`${pageNumber}:${blockId}`} settings={pageSettings.blocks?.[blockId] ?? {}}
                update={updateBlock} sourceTypes={sourceTypes} />
            )}
            {designMode && blockDesign && target && !editing && <>
              <label className="guid-field">최초 작성 방식
                <select value={blockDesign.mode ?? 'MANUAL'} onChange={event =>
                  changeWritingMode(event.target.value)}>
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
        </div>}
      </fieldset>
      {generating && <SectionMessage>생성 요청을 보내고 있어요.</SectionMessage>}
      {error && (
        <SectionMessage kind="danger">
          <div>
            <p>{error}</p>
            {!editing && <p>입력한 내용은 유지돼요. 다시 요청하거나 아래에서 직접 저장해 편집할 수 있어요.</p>}
            {Object.values(fieldErrors).length > 0 &&
              <ul>{[...new Set(Object.values(fieldErrors))].map(message => <li key={message}>{message}</li>)}</ul>}
          </div>
        </SectionMessage>
      )}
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
          disabled={editingDisabled}
          onRestore={detail => {
            applyGuideDetail(detail)
            setActiveId(null)
            notify('success', '저장했어요.')
            setError(null)
          }} />}
        {!editing && <>
          <button className="button-primary" type="submit" value="CREATE" disabled={submitting}>
            {submitting ? '처리 중…' : '바로 생성'}
          </button>
          <button className="button-outline" type="submit" value="REVIEW" disabled={submitting}>계획 먼저 검토</button>
        </>}
        <button value="MANUAL" className={editing ? 'button-large' : 'button-outline button-muted'} type="submit" disabled={editingDisabled || (editing && !dirty)}>
          {submitting && !generating ? '저장 중…' : editing ? '가이드 저장' : '직접 작성'}
        </button>
        {editing && !showAiSettings && !needsLayout && (!designMode || needsPlan) && (
          <GuideGenerationActions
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
      <p>작성 가이드 · {templateDocumentTypes[template.documentType]}</p>
      {draft}
      {changingCompany && <CompanyChange options={regenerationChoices} edits={pageEdits} sourceTypes={sourceTypes}
        submitting={submitting} onClose={() => setChangingCompany(false)} onApply={changeCompany} />}
      {showRegeneration && <RegenerationDialog documentCopy={savedGuide?.documentCopy}
        options={regenerationChoices} submitting={submitting} error={error}
        missingBrief={missingBrief} onClearError={() => setError(null)} onCancel={() => setShowRegeneration(false)}
        onConfirm={request => submitGuide(request.scope, request)} />}
    </GuideScreen>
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

function SavedGuide({ reviewPlan, onReviewClosed, notify, guideId, onBack, sourceTypes, onRequestDelete, onJobAccepted }) {
  const [result, retry] = useLoad(fetchGuideDraft, guideId)

  if (result?.data) {
    return <GuideDraft reviewPlan={reviewPlan} onReviewClosed={onReviewClosed} notify={notify} onJobAccepted={onJobAccepted} onRequestDelete={onRequestDelete} documentId={guideId} template={result.data.template} savedGuide={result.data}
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

const loadPreferences = (_, signal) => fetchData('/api/writing-preferences', signal)

function NewGuide({ onJobAccepted, notify, onBack, sourceTypes, onOpenGuide }) {
  const [documentType, setDocumentType] = useState('RESUME')
  const [loaded, retryPreferences] = useLoad(loadPreferences, 'preferences')
  const [saved, setSaved] = useState(null)
  const [savingPreferences, setSavingPreferences] = useState(false)
  const preferences = saved ?? loaded?.data
  const [selections, setSelections] = useState({})
  const templateId = selections[documentType] !== undefined ? selections[documentType]
    : preferences?.templates[documentType] ?? null
  const [submitting, setSubmitting] = useState(false)
  const [title, setTitle] = useState(null)
  const [common, setCommon] = useState({})
  const [automatic, setAutomatic] = useState(true)
  const [global, setGlobal] = useState(null)
  const creation = { preferences, savingPreferences, title, setTitle, global, setGlobal, common, automatic, setAutomatic, updateCommon: patch => setCommon({ ...common, ...patch }),
    changed: !automatic || Object.keys(selections).length > 0 || !!global || documentType !== 'RESUME' || title !== null || Object.keys(common).length > 0 }
  const [templates, retryTemplates] = useLoad(loadTemplates, 'templates')
  const [detail, retryDetail] = useLoad(loadTemplate, templateId)
  const availableTemplates = templates?.data?.filter(template => template.document_type === documentType) ?? []
  const starter = useMemo(() => starterTemplate(documentType), [documentType])
  const detailTemplate = !preferences ? null : !templateId ? starter : detail?.data?.documentType === documentType ? detail.data : null
  useUnsavedChanges(!detailTemplate && creation.changed)

  return (
    <GuideScreen title="문서 만들기" closeLabel="문서 만들기 닫기" onBack={onBack} busy={submitting}>
      <fieldset className="guid-template-fields ui-panel" disabled={submitting || savingPreferences}>
        <h2>문서 기본 설정</h2>
        <label className="guid-field">문서 유형
          <select required value={documentType} onChange={event => setDocumentType(event.target.value)}>
            {Object.entries(templateDocumentTypes).map(([type, label]) => <option key={type} value={type}>{label}</option>)}
          </select>
        </label>
        <label className="guid-field">템플릿
          <select value={templateId ?? ''} onChange={event => setSelections({ ...selections, [documentType]: Number(event.target.value) || null })}
            disabled={!preferences || !availableTemplates.length}>
            <option value="">AI 자동 설계</option>
            {availableTemplates.map(template => (
              <option key={template.template_id} value={template.template_id}>{template.title}</option>
            ))}
          </select>
        </label>
      </fieldset>
      {!loaded && <SectionMessage>개인 설정을 불러오는 중이에요.</SectionMessage>}
      {loaded?.error && <SectionMessage kind="danger">개인 설정을 불러오지 못했어요.
        <button type="button" onClick={retryPreferences}>다시 시도</button></SectionMessage>}
      {preferences && <>
        <p>템플릿 · {selections[documentType] !== undefined ? '직접 선택' : templateId ? '개인 기본값' : '기본값 없음'}</p>
        <WritingPreferences key={preferences.revision} saved={preferences} templates={templates?.data ?? []}
          busy={submitting} saving={savingPreferences} setSaving={setSavingPreferences}
          onReload={() => { setSaved(null); retryPreferences(); retryTemplates() }}
          onSave={value => { setSaved(value); notify('success', '개인 작성 설정을 저장했어요.') }} />
      </>}
      {!templates && <SectionMessage>템플릿 목록을 불러오는 중이에요.</SectionMessage>}
      {templates?.error && (
        <SectionMessage kind="danger">
          <div><p>템플릿 목록을 불러오지 못했어요.</p><button type="button" onClick={retryTemplates}>다시 시도</button></div>
        </SectionMessage>
      )}
      {!templateId && <p>문서 유형에 맞춰 AI가 항목과 순서를 정해요. 직접 작성은 한 항목으로 시작해요.</p>}
      {templateId !== null && !detail && <SectionMessage>템플릿을 불러오는 중이에요.</SectionMessage>}
      {detail?.error && <SectionMessage kind="danger">
        <div><p>{detail.error}</p><button type="button" onClick={retryDetail}>다시 시도</button></div>
      </SectionMessage>}
      {detail?.data && !detailTemplate && <SectionMessage kind="danger">가이드 유형과 템플릿의 유형이 달라요.</SectionMessage>}
      {detailTemplate && (
        <GuideDraft notify={notify} key={templateId ?? documentType} creation={creation} onJobAccepted={onJobAccepted} templateId={templateId} template={detailTemplate} sourceTypes={sourceTypes}
          onBusy={setSubmitting} onOpenGuide={onOpenGuide} />
      )}
    </GuideScreen>
  )
}

export default function GuideEditor({ reviewPlan, onReviewClosed, notify, guideId, onBack, sourceTypes, onOpenGuide, onRequestDelete, onJobAccepted }) {
  return guideId === null
    ? <NewGuide onJobAccepted={onJobAccepted} notify={notify} onBack={onBack} sourceTypes={sourceTypes} onOpenGuide={onOpenGuide} />
    : <SavedGuide reviewPlan={reviewPlan} onReviewClosed={onReviewClosed} notify={notify} onJobAccepted={onJobAccepted} onRequestDelete={onRequestDelete} guideId={guideId} onBack={onBack} sourceTypes={sourceTypes} />
}

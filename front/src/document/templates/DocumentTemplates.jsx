import { useContext, useEffect, useState } from 'react'
import { ChevronLeft, Info } from 'lucide-react'
import './DocumentTemplates.css'
import { WorkspaceContext, useUnsavedChanges } from '../../workspaceNavigation.js'
import DocumentCardGrid from '../DocumentCardGrid.jsx'
import DocumentEditor from '../editor/DocumentEditor.jsx'
import { copyTemplate, deleteTemplate, getTemplate, getTemplates, newTemplate, saveTemplate, templateTypes } from './documentTemplates.js'

// onApply receives an independent { templateId, documentType, content } document draft.
export default function DocumentTemplates({ documentType, onApply, notify }) {
  if (documentType != null && !Object.hasOwn(templateTypes, documentType)) return null
  return <TemplateManager key={documentType} documentType={documentType} onApply={onApply} notify={notify} />
}

function TemplateManager({ documentType, onApply, notify }) {
  const [type, setType] = useState('RESUME')
  const selectedType = documentType ?? type
  const [page, setPage] = useState(1)
  const [loaded, setLoaded] = useState(null)
  const result = loaded?.type === selectedType && loaded.page === page ? loaded.data : null
  const { requestLeave } = useContext(WorkspaceContext)
  const [draft, setDraft] = useState(null)
  const [baseline, setBaseline] = useState(null)
  const structureChanged = draft?.structure !== baseline?.structure
    && JSON.stringify(draft.structure) !== JSON.stringify(baseline.structure)
  useUnsavedChanges(draft?.title !== baseline?.title || structureChanged)
  const [historyTarget, setHistoryTarget] = useState(null)
  const [editorSession, setEditorSession] = useState(0)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [refresh, setRefresh] = useState(0)

  useEffect(() => {
    let active = true
    getTemplates(selectedType, page).then(data => {
      if (!active) return
      const lastPage = Math.max(1, data.totalPages)
      if (page > lastPage) setPage(lastPage)
      else setLoaded({ type: selectedType, page, data })
    }).catch(error => {
      if (active) setLoaded({ type: selectedType, page, data: { error: error.message } })
    })
    return () => { active = false }
  }, [selectedType, page, refresh])

  async function run(action) {
    setBusy(true)
    setMessage('')
    try {
      await action()
    } catch (error) {
      setMessage(error.message)
    } finally {
      setBusy(false)
    }
  }

  // Saving a new template assigns its ID without starting another editing session.
  function openTemplate(template) {
    setEditorSession(session => session + 1)
    setBaseline(template)
    setDraft(template)
    setMessage('')
  }

  function closeTemplate() {
    setDraft(null)
    setBaseline(null)
    setMessage('')
    reload()
  }

  function reload() {
    setLoaded(null)
    setPage(1)
    setRefresh(value => value + 1)
  }

  function editTemplate(item) {
    run(async () => openTemplate(await getTemplate(item.templateId)))
  }

  function removeTemplate(item) {
    if (window.confirm(item.title + ' 템플릿을 삭제할까요? 적용한 문서는 유지됩니다.')) {
      run(async () => { await deleteTemplate(item); reload() })
    }
  }

  if (!draft) return <section aria-label="문서 템플릿">
    <div className="career-library-heading">
      <h1>템플릿</h1>
      <button className="button-primary" type="button" disabled={busy}
        onClick={() => openTemplate(newTemplate(selectedType))}>새 템플릿</button>
    </div>
    {!documentType && <div className="career-category-options" role="group" aria-label="문서 유형">
      {Object.entries(templateTypes).map(([value, label]) => (
        <button key={value} type="button" aria-pressed={type === value} disabled={busy}
          onClick={() => {
            if (value === type) return
            setType(value)
            setMessage('')
            setLoaded(null)
            setPage(1)
          }}>{label}</button>
      ))}
    </div>}
    {message && <p role="alert">{message}</p>}
    <DocumentCardGrid label="템플릿 목록" loadingTitle="템플릿을 불러오고 있어요."
      emptyTitle="저장된 템플릿이 없습니다." result={result} pageNumber={page} pending={busy}
      typeLabels={templateTypes} onOpen={editTemplate}
      onRetry={() => { setLoaded(null); setRefresh(value => value + 1) }}
      onChangePage={number => { setLoaded(null); setPage(number); setMessage('') }}
      renderActions={item => <>
        <button type="button" disabled={busy} aria-label="편집" aria-description={item.title} title="편집"
          onClick={() => editTemplate(item)}>
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="m14 6 4 4M4 20l4.5-1 11-11a2.8 2.8 0 0 0-4-4l-11 11L4 20Z" />
          </svg>
        </button>
        {onApply && <button type="button" disabled={busy} aria-label="적용" aria-description={item.title} title="적용"
          onClick={() => run(async () => onApply(await copyTemplate(item)))}>
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12l4 4L19 6" /></svg>
        </button>}
        <button type="button" data-action="delete" disabled={busy} aria-label="삭제" aria-description={item.title}
          title="삭제" onClick={() => removeTemplate(item)}>
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="M4 7h16M9 7V4h6v3m3 0-1 13H7L6 7m4 4v5m4-5v5" />
          </svg>
        </button>
      </>} />
  </section>

  return <section className="template-editor" aria-label="문서 템플릿">
    {message && <p role="alert">{message}</p>}
    <fieldset disabled={busy} inert={busy}>
      <div className="template-editor-header">
        <button type="button" className="template-editor-back" aria-label="목록" title="템플릿 목록으로 돌아가기"
          onClick={() => requestLeave(closeTemplate)}>
          <ChevronLeft aria-hidden="true" strokeWidth={3} />
        </button>
        <input aria-label="템플릿 이름" placeholder="템플릿 이름" value={draft.title}
          onChange={event => setDraft({ ...draft, title: event.target.value })} />
        <button type="button" className="template-editor-info" popoverTarget="template-info"
          aria-label={`${templateTypes[selectedType]} 템플릿 저장 안내`} title="템플릿 저장 안내">
          <Info size={18} aria-hidden="true" />
        </button>
        <div id="template-info" popover="auto" className="template-editor-description">
          <h2>{templateTypes[selectedType]} 템플릿</h2>
          <p>배치와 디자인만 저장합니다. 입력한 글과 표 안의 내용은 저장되지 않습니다.</p>
        </div>
        <div className="template-editor-history" ref={setHistoryTarget} />
        <button type="button" className="button-primary" disabled={!draft.title.trim()}
          aria-describedby="template-info" onClick={() => run(async () => {
            const saved = await saveTemplate(draft)
            setBaseline(saved)
            setDraft(saved)
            notify('success', '저장했어요.')
            reload()
          })}>저장</button>
      </div>
      <DocumentEditor key={editorSession} variant="template" historyTarget={historyTarget} content={draft.structure}
        onChange={structure => setDraft({ ...draft, structure })} />
    </fieldset>
  </section>
}

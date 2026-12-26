import { useContext, useEffect, useState } from 'react'
import { WorkspaceContext, useUnsavedChanges } from '../../workspaceNavigation.js'
import DocumentEditor from '../editor/DocumentEditor.jsx'
import { copyTemplate, deleteTemplate, getTemplate, getTemplates, newTemplate, saveTemplate, templateTypes } from './documentTemplates.js'

// onApply receives an independent { templateId, documentType, content } document draft.
export default function DocumentTemplates({ documentType, onApply }) {
  if (documentType != null && !Object.hasOwn(templateTypes, documentType)) return null
  return <TemplateManager key={documentType} documentType={documentType} onApply={onApply} />
}

function TemplateManager({ documentType, onApply }) {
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
  const [editorSession, setEditorSession] = useState(0)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [refresh, setRefresh] = useState(0)

  useEffect(() => {
    let active = true
    getTemplates(selectedType, page).then(data => {
      if (active) setLoaded({ type: selectedType, page, data })
    }).catch(error => { if (active) setMessage(error.message) })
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

  return <section aria-label="문서 템플릿">
    <h2>{templateTypes[selectedType]} 템플릿</h2>
    <p role="status">{message}</p>
    <fieldset disabled={busy} inert={busy}>
      {draft ? <>
        <label>템플릿 이름 <input value={draft.title}
          onChange={event => setDraft({ ...draft, title: event.target.value })} /></label>
        <p>배치와 디자인만 저장합니다. 입력한 글과 표 안의 내용은 저장되지 않습니다.</p>
        <button type="button" disabled={!draft.title.trim()} onClick={() => run(async () => {
          const saved = await saveTemplate(draft)
          setBaseline(saved)
          setDraft(saved)
          setMessage('저장했습니다.')
          reload()
        })}>저장</button>
        <button type="button" onClick={() => requestLeave(closeTemplate)}>목록</button>
        <DocumentEditor key={editorSession} content={draft.structure}
          onChange={structure => setDraft({ ...draft, structure })} />
      </> : <>
        {!documentType && <label>문서 유형 <select value={type} onChange={event => {
          setType(event.target.value)
          setPage(1)
          setMessage('')
        }}>
          {Object.entries(templateTypes).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
        </select></label>}
        <button type="button" onClick={() => openTemplate(newTemplate(selectedType))}>새 템플릿</button>
        {result?.items.length === 0 && <p>저장된 템플릿이 없습니다.</p>}
        <ul>{result?.items.map(item => <li key={item.templateId}>
          {item.title}
          <button type="button" onClick={() => run(async () => openTemplate(await getTemplate(item.templateId)))}>편집</button>
          {onApply && <button type="button" onClick={() => run(async () => onApply(await copyTemplate(item)))}>적용</button>}
          <button type="button" onClick={() => {
            if (window.confirm(item.title + ' 템플릿을 삭제할까요? 적용한 문서는 유지됩니다.')) {
              run(async () => { await deleteTemplate(item); reload() })
            }
          }}>삭제</button>
        </li>)}</ul>
        {page > 1 && <button type="button" onClick={() => setPage(page - 1)}>이전</button>}
        {page < result?.totalPages && <button type="button" onClick={() => setPage(page + 1)}>다음</button>}
      </>}
    </fieldset>
  </section>
}

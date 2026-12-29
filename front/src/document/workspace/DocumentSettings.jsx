import { BookOpen, ChevronRight, Database, FileText, Layers, Link2, X } from 'lucide-react'
import { useCallback, useContext, useEffect, useRef, useState } from 'react'
import { WorkspaceContext } from '../../workspaceNavigation.js'
import { canApplyGuide } from '../../guideSource.js'
import { pageLayout } from '../editor/editorReducer.js'
import { documentTypes, getOptions, toggleSource } from './documents.js'

function useOptions(path, revision) {
  const [result, setResult] = useState({ items: [] })
  const [retry, setRetry] = useState(0)
  useEffect(() => {
    if (!path) return
    const controller = new AbortController()
    getOptions(path, controller.signal).then(items => {
      if (!controller.signal.aborted) setResult({ items, revision })
    }).catch(error => {
      if (!controller.signal.aborted) setResult({ items: [], error: error.message })
    })
    return () => controller.abort()
  }, [path, retry, revision])
  return { ...result, reload: () => setRetry(value => value + 1) }
}

function SourceDialog({ id, SourceForm, SourceEditor, close, saved }) {
  const dialog = useRef(null)
  const workspace = useContext(WorkspaceContext)
  const [message, setMessage] = useState('')
  const notify = useCallback((kind, text) => setMessage(kind === 'error' ? text : ''), [])
  const Form = id ? SourceEditor : SourceForm
  useEffect(() => {
    const element = dialog.current
    element.showModal()
    return () => element.close()
  }, [])
  return <dialog className="document-source-dialog" ref={dialog} aria-label={id ? '소스 수정' : '소스 등록'}
    onCancel={event => { event.preventDefault(); if (!dialog.current.querySelector('fieldset:disabled')) close() }}>
    {message && <p role="alert">{message}</p>}
    <WorkspaceContext.Provider value={{ ...workspace, setDirty: ignorePopupDirty }}>
      <Form embedded sourceId={id} onList={close} onSaved={saved} notify={notify} />
    </WorkspaceContext.Provider>
  </dialog>
}

// The parent owns navigation protection while the modal is open.
function ignorePopupDirty() {}

const categories = { MATERIAL: '소재', TARGET_COMPANY: '지원회사', GUIDE: '가이드', REFERENCE: '레퍼런스' }

function LayoutPreview({ page }) {
  const { innerWidth, innerHeight } = pageLayout(page)
  return <div className="document-layout" aria-label="참고 디자인" style={{ aspectRatio: innerWidth / innerHeight }}>
    {page.blocks.map(block => <span key={block.blockId} style={{
      left: block.x / innerWidth * 100 + '%', top: block.y / innerHeight * 100 + '%',
      width: block.width / innerWidth * 100 + '%', height: block.height / innerHeight * 100 + '%',
      background: block.color,
    }} />)}
  </div>
}

function SettingRow({ icon: Icon, label, value, onClick }) {
  return <button className="document-setting-row" onClick={onClick}>
    <Icon size={23} />
    <span>{label}<small>{value}</small></span>
    <ChevronRight size={18} />
  </button>
}

function SettingsDialog({ title, close, children }) {
  const dialog = useRef(null)
  useEffect(() => {
    const element = dialog.current
    element.showModal()
    return () => element.close()
  }, [])
  return <dialog ref={dialog} className="document-setting-dialog" aria-label={title}
    onCancel={event => { event.preventDefault(); close() }}>
    <header><h2>{title}</h2><button aria-label="닫기" onClick={close}><X size={18} /></button></header>
    {children}
    <button className="button-primary" onClick={close}>완료</button>
  </dialog>
}

export default function DocumentSettings({ draft, saving, change, changeType, onContext, suggest, applyTemplate,
  popup, setPopup, SourceForm, SourceEditor, guideChange, dismissGuide, chatStarted }) {
  const sources = useOptions('/api/sources', guideChange)
  const templates = useOptions(draft.documentType === 'COVER_LETTER' ? null : '/api/templates')
  const matching = templates.items.filter(item => item.documentType === draft.documentType)
  const template = matching.find(item => item.templateId === draft.templateId)
  const selected = draft.sourceIds
  const guide = guideChange?.review && sources.revision === guideChange
    && sources.items.find(item => item.sourceType === 'GUIDE' && item.sourceId === guideChange.sourceId)
  const byId = new Map(sources.items.map(item => [item.sourceId, item]))

  function approveGuide(approvedDocumentIds) {
    const { referenceIds, companyId } = guideChange
    if (referenceIds.some(id => byId.get(id)?.sourceType !== 'REFERENCE')
      || (companyId != null && byId.get(companyId)?.sourceType !== 'TARGET_COMPANY')
      || selected.some(id => !byId.has(id))) {
      window.alert('참고 자료를 확인할 수 없어요. 자료를 다시 선택해 주세요.')
      return
    }
    const conflict = chatStarted || selected.some(id => byId.get(id).sourceType === 'GUIDE' && id !== guide.sourceId)
    const confirmed = !conflict || window.confirm('기존 가이드나 대화와 충돌할 수 있어요. 이 문서에 새 지침을 연결할까요?')
    if (!canApplyGuide(draft.documentId, approvedDocumentIds, conflict, confirmed)) return
    const keep = selected.filter(id => byId.get(id).sourceType !== 'GUIDE'
      && !(companyId && byId.get(id).sourceType === 'TARGET_COMPANY'))
    const sourceIds = [...new Set([...keep, guide.sourceId, ...referenceIds, ...(companyId ? [companyId] : [])])]
    change({ sourceIds }, suggestedTitle(sourceIds))
    dismissGuide()
  }
  function suggestedTitle(ids) {
    const company = sources.items.find(item => item.sourceType === 'TARGET_COMPANY' && ids.includes(item.sourceId))
    return [company?.name, documentTypes[draft.documentType]].filter(Boolean).join(' ')
  }
  useEffect(() => {
    onContext({ structure: template?.structure })
  }, [onContext, template])
  const [setting, setSetting] = useState(null)
  const sourceGroups = {
    소스: ['MATERIAL', 'TARGET_COMPANY'], 가이드: ['GUIDE'], 레퍼런스: ['REFERENCE'],
  }
  function selectedNames(type) {
    return selected.map(id => byId.get(id)).filter(item => item?.sourceType === type)
      .map(item => item.name).join(', ') || '선택 안 함'
  }
  return <><aside className="document-settings">
    <h2>작업 설정</h2>
    {guide && <section aria-label="가이드 적용 검토">
      <p>‘{guide.name}’{[...guideChange.referenceIds, guideChange.companyId].filter(Boolean)
        .map(id => ' · ' + (byId.get(id)?.name ?? '확인 불가'))}을 이 문서에 연결할까요?</p>
      <button onClick={() => approveGuide([draft.documentId])}>이 문서에 적용</button>
      <button onClick={dismissGuide}>건너뛰기</button>
    </section>}
    <SettingRow icon={FileText} label="문서 유형" value={documentTypes[draft.documentType]} onClick={() => setSetting('문서 유형')} />
    {draft.documentType !== 'COVER_LETTER' && <SettingRow icon={Layers} label="템플릿"
      value={template?.title ?? (draft.templateId ? '연결된 템플릿' : '선택 안 함')} onClick={() => setSetting('템플릿')} />}
    <SettingRow icon={Database} label="소스" value={selected.length + '개'} onClick={() => setSetting('소스')} />
    <SettingRow icon={BookOpen} label="가이드" value={selectedNames('GUIDE')} onClick={() => setSetting('가이드')} />
    <SettingRow icon={Link2} label="레퍼런스" value={selectedNames('REFERENCE')} onClick={() => setSetting('레퍼런스')} />
    {setting && <SettingsDialog title={setting} close={() => setSetting(null)}>
      {setting === '문서 유형' && <>
        <label>문서 유형<select disabled={saving || Boolean(draft.documentId)} value={draft.documentType}
          onChange={event => changeType(event.target.value)}>
          {Object.entries(documentTypes).map(([type, label]) => <option key={type} value={type}>{label}</option>)}
        </select></label>
        <button onClick={() => suggest(suggestedTitle(selected))}>제목 다시 제안</button>
        <p>기본 AI · ChatGPT</p>
      </>}
      {setting === '템플릿' && <>
        <label>템플릿<select value={draft.templateId ?? ''}
          onChange={event => change({ templateId: Number(event.target.value) || null })}>
          <option value="">선택 안 함</option>
          {draft.templateId && !template && <option value={draft.templateId}>연결된 템플릿</option>}
          {matching.map(item => <option key={item.templateId} value={item.templateId}>{item.title}</option>)}
        </select></label>
        {templates.error && <p role="alert">{templates.error}<button onClick={templates.reload}>다시 시도</button></p>}
        {template && <button disabled={saving} onClick={() => { setSetting(null); applyTemplate(template) }}>템플릿 적용</button>}
        {template?.structure?.pages?.map(page => <LayoutPreview key={page.pageId} page={page} />)}
      </>}
      {sourceGroups[setting] && <>
        <button onClick={() => setPopup({})}>소스 등록</button>
        {sources.error && <p role="alert">{sources.error}<button onClick={sources.reload}>다시 시도</button></p>}
        {sourceGroups[setting].map(category => {
          const label = categories[category]
          const items = sources.items.filter(item => (categories[item.sourceType] ? item.sourceType : 'MATERIAL') === category)
          const single = category === 'GUIDE' || category === 'TARGET_COMPANY'
          const occupied = single && items.some(item => selected.includes(item.sourceId))
          return <details key={category} open>
            <summary>{label} · {items.filter(item => selected.includes(item.sourceId)).length}{single && ' / 1'}</summary>
            {!items.length && <small>등록한 자료가 없어요.</small>}
            {items.map(item => <div key={item.sourceId}>
              <label><input type="checkbox" checked={selected.includes(item.sourceId)}
                disabled={occupied && !selected.includes(item.sourceId)}
                onChange={() => {
                  const sourceIds = toggleSource(selected, item, sources.items)
                  change({ sourceIds }, suggestedTitle(sourceIds))
                }} />{item.name}</label>
              <button aria-label={item.name + ' 수정'} onClick={() => setPopup({ id: item.sourceId })}>수정</button>
            </div>)}
          </details>
        })}
        {selected.filter(id => !sources.items.some(item => item.sourceId === id)).map(id =>
          <button key={id} onClick={() => change({ sourceIds: selected.filter(value => value !== id) })}>소스 #{id} 연결 해제</button>)}
      </>}
    </SettingsDialog>}
  </aside>
    {popup && <SourceDialog id={popup.id} SourceForm={SourceForm} SourceEditor={SourceEditor}
      close={() => setPopup(null)} saved={sourceId => {
        if (popup.id !== sourceId && selected.includes(popup.id) && byId.get(popup.id)?.sourceType === 'GUIDE'
          && canApplyGuide(draft.documentId, [draft.documentId], chatStarted,
            !chatStarted || window.confirm('진행한 대화와 충돌할 수 있어요. 복사한 가이드로 교체할까요?'))) {
          change({ sourceIds: selected.map(id => id === popup.id ? sourceId : id) })
        }
        setPopup(null)
        setSetting(null)
        sources.reload()
      }} />}
  </>
}

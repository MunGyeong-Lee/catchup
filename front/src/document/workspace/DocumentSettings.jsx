import DocumentDisclosure from '../DocumentDisclosure.jsx'
import { BookOpen, Building2, ChevronRight, Database, FileText, Layers, Link2, X } from 'lucide-react'
import { useCallback, useContext, useEffect, useLayoutEffect, useRef, useState } from 'react'
import { WorkspaceContext } from '../../workspaceNavigation.js'
import { pageLayout } from '../editor/editorReducer.js'
import { documentTypes, getOptions, toggleSource } from './documents.js'

function useOptions(path) {
  const [result, setResult] = useState({ items: [] })
  const [retry, setRetry] = useState(0)
  useEffect(() => {
    if (!path) return
    const controller = new AbortController()
    getOptions(path, controller.signal).then(items => {
      if (!controller.signal.aborted) setResult({ items, retry })
    }).catch(error => {
      if (!controller.signal.aborted) setResult({ items: [], error: error.message, retry })
    })
    return () => controller.abort()
  }, [path, retry])
  const reload = useCallback(() => setRetry(value => value + 1), [])
  return result.retry === retry ? { ...result, reload } : { items: [], loading: true, reload }
}

function SourceDialog({ id, SourceForm, SourceEditor, close, saved, notify }) {
  const dialog = useRef(null)
  const workspace = useContext(WorkspaceContext)
  const [message, setMessage] = useState('')
  const notifySource = useCallback((kind, text) => {
    if (kind === 'error') setMessage(text)
    else notify(kind, text)
  }, [notify])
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
      <Form embedded sourceId={id} onList={close} onSaved={saved} notify={notifySource} />
    </WorkspaceContext.Provider>
  </dialog>
}

// The parent owns navigation protection while the modal is open.
function ignorePopupDirty() {}

const categories = {
  MATERIAL: { label: '소재', icon: Layers },
  TARGET_COMPANY: { label: '지원회사', icon: Building2, single: true },
  GUIDE: { label: '가이드', icon: BookOpen, single: true },
  REFERENCE: { label: '레퍼런스', icon: Link2 },
}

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
  popup, setPopup, SourceForm, SourceEditor, notify, chatStarted }) {
  const sources = useOptions('/api/sources')
  const templates = useOptions(draft.documentType === 'COVER_LETTER' ? null : '/api/templates')
  const matching = templates.items.filter(item => item.documentType === draft.documentType)
  const template = matching.find(item => item.templateId === draft.templateId)
  const selected = draft.sourceIds
  const byId = new Map(sources.items.map(item => [item.sourceId, item]))

  function suggestedTitle(ids) {
    const company = sources.items.find(item => item.sourceType === 'TARGET_COMPANY' && ids.includes(item.sourceId))
    return [company?.name, documentTypes[draft.documentType]].filter(Boolean).join(' ')
  }
  const sourcesReady = selected.every(id => Boolean(byId.get(id)?.sourceType))
  const hasReference = sourcesReady && selected.some(id => byId.get(id).sourceType === 'REFERENCE')
  const reloadSources = sources.reload
  useLayoutEffect(() => {
    onContext({ structure: template?.structure, hasReference, sourcesReady, loadingSources: sources.loading, reloadSources })
  }, [onContext, template, hasReference, sourcesReady, sources.loading, reloadSources])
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
          const { label, icon, single } = categories[category]
          const items = sources.items.filter(item => (categories[item.sourceType] ? item.sourceType : 'MATERIAL') === category)
          const selectedCount = items.filter(item => selected.includes(item.sourceId)).length
          const occupied = single && selectedCount > 0
          return <DocumentDisclosure key={category} initiallyOpen icon={icon} title={label}
            badge={single ? `${selectedCount} / 1개 선택` : `${selectedCount}개 선택`}>
            {!items.length && <small>등록한 자료가 없어요.</small>}
            {items.map(item => <div className="document-source-option" key={item.sourceId}>
              <label><input type="checkbox" checked={selected.includes(item.sourceId)}
                disabled={occupied && !selected.includes(item.sourceId)}
                onChange={() => {
                  if (category === 'GUIDE' && chatStarted
                    && !window.confirm('진행한 AI 대화와 충돌할 수 있어요. 가이드 연결을 변경할까요?')) return
                  const sourceIds = toggleSource(selected, item, sources.items)
                  change({ sourceIds }, suggestedTitle(sourceIds))
                }} />{item.name}</label>
              <button aria-label={item.name + ' 수정'} onClick={() => setPopup({ id: item.sourceId })}>수정</button>
            </div>)}
          </DocumentDisclosure>
        })}
        {!sources.loading && selected.filter(id => !byId.get(id)?.sourceType).map(id =>
          <button key={id} onClick={() => change({ sourceIds: selected.filter(value => value !== id) })}>소스 #{id} 연결 해제</button>)}
      </>}
    </SettingsDialog>}
  </aside>
    {popup && <SourceDialog id={popup.id} notify={notify} SourceForm={SourceForm} SourceEditor={SourceEditor}
      close={() => setPopup(null)} saved={() => {
        setPopup(null)
        setSetting(null)
        sources.reload()
      }} />}
  </>
}

import { ArrowUp, Bot, ChevronLeft, Download, Ellipsis, Square } from 'lucide-react'
import CareerLibraryHeader from '../../CareerLibraryHeader.jsx'
import { useContext, useEffect, useLayoutEffect, useRef, useState } from 'react'
import { WorkspaceContext, useListPage, useUnsavedChanges } from '../../workspaceNavigation.js'
import { AiConnectionPanel } from '../../AiConnectionPanel.jsx'
import DocumentCardGrid from '../DocumentCardGrid.jsx'
import DocumentEditor from '../editor/DocumentEditor.jsx'
import { copyTemplate } from '../templates/documentTemplates.js'
import QuestionEditor from '../questions/QuestionEditor.jsx'
import { validateQuestions } from '../questions/questions.js'
import useDocumentDraft from '../drafts/useDocumentDraft.js'
import { createDraftStore } from '../drafts/draftStore.js'
import { downloadDocument, exportFormats } from '../export/documentExport.js'
import DocumentSettings from './DocumentSettings.jsx'
import useWorkspaceChat from './useWorkspaceChat.js'
import { createDraft, deleteDocument, documentTypes, getPage, mergeSavedDocument, requestDocument, saveDocument } from './documents.js'
import './DocumentWorkspace.css'

export default function DocumentWorkspace(props) {
  // First save updates the history entry without reloading over subsequent edits.
  const [documentId] = useState(props.documentId)
  const { back } = useContext(WorkspaceContext)
  const [initial, setInitial] = useState(() => documentId ? null : { ...createDraft(props.template?.documentType), ...props.template })
  const [error, setError] = useState('')
  const [attempt, setAttempt] = useState(0)
  useEffect(() => {
    if (!documentId) return
    const controller = new AbortController()
    requestDocument(documentId, { signal: controller.signal }).then(data => {
      if (!controller.signal.aborted) setInitial(data)
    }).catch(failure => {
      if (!controller.signal.aborted) setError(failure.message)
    })
    return () => controller.abort()
  }, [documentId, attempt])
  if (!initial) return <main className="career-library-content">
    <button onClick={back}>내 문서</button>
    {error ? <p role="alert">{error}<button onClick={() => { setError(''); setAttempt(attempt + 1) }}>다시 시도</button></p>
      : <p role="status">문서를 불러오고 있어요.</p>}
  </main>
  return <WorkspaceSession {...props} initial={initial} />
}

function ChatSettings({ onClose }) {
  const dialog = useRef(null)
  useLayoutEffect(() => {
    const element = dialog.current
    element.showModal()
    return () => element.close()
  }, [])
  return <dialog ref={dialog} className="document-source-dialog" aria-label="AI 설정"
    onCancel={event => { event.preventDefault(); onClose() }}>
    <button type="button" onClick={onClose}>문서로 돌아가기</button>
    <AiConnectionPanel />
  </dialog>
}

function WorkspaceSession({ initial, accountId, SourceForm, SourceEditor, notify }) {
  const [historyTarget, setHistoryTarget] = useState(null)
  const { navigate, back, leave, requestLeave } = useContext(WorkspaceContext)
  const [draft, setDraft] = useState(initial)
  const [baseline, setBaseline] = useState(initial.templateId && !initial.documentId ? null : initial)
  const [sessionId] = useState(() => crypto.randomUUID())
  const [editorKey, setEditorKey] = useState(sessionId)
  const [popup, setPopup] = useState(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [showChatSettings, setShowChatSettings] = useState(false)
  const [message, setMessage] = useState('')
  const messageList = useRef(null)
  const [previews, setPreviews] = useState({})
  const [titleEdited, setTitleEdited] = useState(Boolean(initial.documentId))
  const alternateContent = useRef(null)
  const [context, setContext] = useState({})
  const local = useDocumentDraft({ accountId, documentId: draft.documentId, sessionId })
  function resolveAssetUrl(id) {
    if (typeof id !== 'string' || !/^[\da-f]{8}-(?:[\da-f]{4}-){3}[\da-f]{12}$/i.test(id)) return null
    if (Object.hasOwn(previews, id)) return previews[id]
    return Number.isSafeInteger(draft.documentId) ? '/api/documents/' + draft.documentId + '/assets/' + id : null
  }

  const chat = useWorkspaceChat(initial.content, sessionId, setDraft, content => {
    if (draft !== baseline || content !== baseline?.content) return local.saveNow({ ...draft, content })
  }, resolveAssetUrl)
  useLayoutEffect(() => {
    const list = messageList.current
    list.scrollTop = list.scrollHeight
  }, [chat.messages, chat.progress])

  const latest = useRef(draft)
  const mounted = useRef(false)
  const persistMerged = useRef(false)
  const oldSlot = useRef(null)
  useLayoutEffect(() => {
    latest.current = draft
    mounted.current = true
    return () => { mounted.current = false }
  }, [draft])
  const dirty = draft !== baseline
  useUnsavedChanges(dirty || busy || chat.pending || Boolean(popup))

  const { schedule, recovery, saveNow } = local
  useEffect(() => {
    if (!dirty || recovery || !schedule) return
    const snapshot = { ...draft, content: chat.draftContent }
    if (!persistMerged.current && !oldSlot.current) {
      schedule(snapshot)
      return
    }
    persistMerged.current = false
    // Keep the new-document slot until its successor has actually been written.
    const previous = oldSlot.current
    Promise.resolve(saveNow(snapshot)).then(async written => {
      if (!written || !previous || !mounted.current) return
      await previous.remove(() => mounted.current && previous === oldSlot.current)
      oldSlot.current = null
    }).catch(() => notify('error', '이전 임시 저장본을 삭제하지 못했어요.'))
  }, [dirty, recovery, schedule, draft, chat.draftContent, saveNow, notify])

  useEffect(() => () => Object.values(previews).forEach(url => URL.revokeObjectURL(url)), [previews])

  function previewImages(images = {}) {
    setPreviews(Object.fromEntries(Object.entries(images).map(([id, file]) => [id, URL.createObjectURL(file)])))
  }

  function change(fields, suggestion) {
    if ('title' in fields) setTitleEdited(true)
    setDraft(previous => ({ ...previous, ...fields, ...(!titleEdited && suggestion && { title: suggestion }) }))
  }

  function changeType(documentType) {
    const next = createDraft(documentType)
    let content = draft.content
    if (Boolean(next.content.pages) !== Boolean(draft.content.pages)) {
      content = alternateContent.current ?? next.content
      alternateContent.current = draft.content
    }
    const key = crypto.randomUUID()
    chat.switchSession(key, content)
    setEditorKey(key)
    setDraft({ ...draft, documentType, content, templateId: null, title: titleEdited ? draft.title : next.title })
  }

  async function applyTemplate(template) {
    if (!window.confirm('현재 본문을 선택한 템플릿의 새 배치로 교체할까요?')) return
    setBusy('applying')
    setError('')
    try {
      const applied = await copyTemplate(template)
      if (!mounted.current || latest.current !== draft) return
      const key = crypto.randomUUID()
      chat.switchSession(key, applied.content)
      setEditorKey(key)
      previewImages()
      setDraft({ ...draft, ...applied, images: undefined })
    } catch (failure) {
      setError(failure.message)
    } finally {
      setBusy(false)
    }
  }

  async function save(copy = false) {
    const validation = draft.content.questions && validateQuestions(draft.content)
    if (validation) return setError(validation)
    const title = copy ? window.prompt('새 문서 제목', draft.title + ' 사본') : draft.title
    if (!title?.trim()) return
    const finishSave = local.beginServerSave()
    setBusy(copy ? 'copying' : 'saving')
    setError('')
    try {
      const saved = await saveDocument({ ...draft, title }, copy)
      if (!mounted.current) return
      setBusy('finishing')
      const settled = await finishSave().catch(() => {
        notify('error', '서버에 저장했지만 임시 저장본을 삭제하지 못했어요.')
        return false
      })
      if (!mounted.current) return
      if (copy) {
        if (settled) navigate({ id: saved.documentId, documentSessionId: crypto.randomUUID() }, true)
        else notify('success', '사본을 저장했어요. 현재 편집 내용은 그대로 유지했어요.')
        return
      }
      const next = mergeSavedDocument(draft, latest.current, saved)
      if (!draft.documentId && !settled && next !== saved) {
        const previous = createDraftStore(accountId, null)
        await previous.read().then(() => { oldSlot.current = previous }).catch(() => {
          notify('error', '이전 임시 저장본을 확인하지 못했어요.')
        })
        if (!mounted.current) return
      }
      persistMerged.current = next !== saved
      chat.edit(next.content)
      previewImages(next.images)
      setDraft(next)
      setBaseline(saved)
      if (!draft.documentId) navigate({ id: saved.documentId }, true)
      notify('success', next === saved ? '저장했어요.' : '저장 요청 후 편집한 내용은 남겨 두었어요.')
    } catch (failure) {
      if (!mounted.current) return
      await local.saveNow(latest.current)
      setError(failure.message)
    } finally {
      setBusy(false)
    }
  }

  async function remove() {
    if (!window.confirm('‘' + draft.title + '’ 문서와 미저장 변경을 삭제할까요?')) return
    setBusy('deleting')
    try {
      await deleteDocument(draft)
      await local.discard().catch(() => notify('error', '임시 저장본을 삭제하지 못했어요.'))
      leave()
    } catch (failure) {
      setError(failure.message)
      setBusy(false)
    }
  }

  async function selectImage() {
    const input = document.createElement('input')
    input.type = 'file'
    input.accept = 'image/png,image/jpeg'
    const file = await new Promise(resolve => {
      input.onchange = () => resolve(input.files[0])
      input.oncancel = () => resolve(null)
      input.click()
    })
    if (!file || !mounted.current || latest.current.documentType !== draft.documentType) return
    const assetId = crypto.randomUUID()
    const images = { ...latest.current.images, [assetId]: file }
    previewImages(images)
    setDraft(previous => ({ ...previous, images }))
    return assetId
  }

  const chatDisabled = chat.pending || !context.sourcesReady
  function send(text) {
    if (chatDisabled) return
    setMessage('')
    chat.send(text, draft, context)
  }

  const blocked = !local.ready || Boolean(recovery) || (busy && busy !== 'saving')
  const saveDisabled = Boolean(busy || chat.pending || !local.ready || recovery)
  function openLibrary(tab) {
    requestLeave(() => navigate({ screen: 'list', id: null, tab, documentSessionId: null }))
  }

  return <main className="document-workspace">
    <CareerLibraryHeader>
      <button onClick={() => openLibrary('sources')}>소스</button>
      <button onClick={() => openLibrary('templates')}>템플릿</button>
      <button aria-current="page" onClick={() => openLibrary('documents')}>내 문서</button>
      <button onClick={() => openLibrary('ai')}>AI 설정</button>
    </CareerLibraryHeader>
    <header className="document-actions">
      <button onClick={back} disabled={busy} aria-label="← 내 문서" title="편집 취소"><ChevronLeft /></button>
      <input aria-label="제목" value={draft.title} placeholder="제목 없음" disabled={blocked || chat.pending}
        onChange={event => change({ title: event.target.value })} />
      {dirty && <small>저장하지 않은 변경</small>}
      <div className="document-history" ref={setHistoryTarget} inert={blocked} />
      {draft.documentId && <>
        <button aria-label="문서 관리" popoverTarget="document-management"><Ellipsis /></button>
        <div popover="auto" id="document-management" className="document-popover">
          <button disabled={saveDisabled} onClick={() => save(true)}>다른 이름으로 저장</button>
          <button disabled={saveDisabled} onClick={remove}>삭제</button>
        </div>
      </>}
      <button className="document-download" disabled={!draft.documentId || dirty || chat.pending || busy}
        popoverTarget="document-formats" title="저장한 문서 다운로드"><Download size={18} />다운로드</button>
      <div popover="auto" id="document-formats" className="document-popover">
        {exportFormats(draft.documentType).map(format =>
          <button key={format} disabled={!draft.documentId || busy || dirty || chat.pending}
            onClick={() => downloadDocument(draft, format).catch(failure => setError(failure.message))}>{format}</button>)}
      </div>
      <button className="button-primary" disabled={saveDisabled || !draft.title.trim()}
        onClick={() => save()}>저장</button>
    </header>
    {error && <p role="alert">{error}</p>}
    {showChatSettings && <ChatSettings onClose={() => setShowChatSettings(false)} />}
    {local.error && <p role="alert">브라우저 임시 저장을 사용할 수 없어요.</p>}
    {recovery && <div role="alert">임시 저장한 ‘{recovery.title}’ 문서가 있어요.
      <button onClick={() => {
        chat.edit(recovery.content)
        previewImages(recovery.images)
        setDraft({ ...recovery, documentId: draft.documentId })
        setTitleEdited(true)
        local.dismissRecovery()
      }}>복구</button>
      <button onClick={() => local.discard().catch(failure => setError(failure.message))}>버리기</button>
    </div>}
    <div className="document-columns" inert={blocked}>
      <div inert={chat.pending}>
        <DocumentSettings draft={draft} saving={Boolean(busy)} change={change} changeType={changeType} onContext={setContext}
          notify={notify} chatStarted={chat.messages.length > 0}
          applyTemplate={applyTemplate}
          suggest={title => { setDraft(previous => ({ ...previous, title })); setTitleEdited(false) }}
          popup={popup} setPopup={setPopup} SourceForm={SourceForm} SourceEditor={SourceEditor} />
      </div>
      <section className="document-chat" inert={Boolean(busy)}>
        <h2>AI 대화</h2>
        <div ref={messageList} className="document-messages" aria-live="polite">
          {!chat.messages.length && <div><Bot /><p>편집할 영역을 선택하고 원하는 내용을 알려 주세요.</p></div>}
          {chat.messages.map((item, index) => <div key={index} className={item.user ? 'user-message' : ''}>
            {!item.user && <Bot />}<p>{item.text}</p>
            {item.options?.map(option => <button key={option} disabled={chatDisabled} onClick={() => send(option)}>{option}</button>)}
          </div>)}
          {chat.progress && <div className="chat-progress">
            <Bot aria-hidden="true" />
            <p>{chat.progress}<span aria-hidden="true"><i /><i /><i /></span></p>
          </div>}
        </div>
        {!context.sourcesReady && (context.loadingSources
          ? <small role="status">선택한 자료를 확인하고 있어요.</small>
          : <div role="alert">선택한 자료를 확인할 수 없어요. 다시 불러오거나 소스 설정에서 연결을 해제해 주세요.
            <button onClick={context.reloadSources}>자료 다시 불러오기</button>
          </div>)}
        {context.hasReference && draft.content.pages && <small role="status">
          페이지나 블록을 선택하면 해당 페이지 전체 이미지를 AI에 보내고 편집 후 한 번 더 검토해요.
        </small>}
        {chat.error && <>
          <p role="alert">{chat.error.text}</p>
          {chat.error.showSettings && <button onClick={() => setShowChatSettings(true)}>AI 설정으로 이동</button>}
          {chat.retry && !(context.hasReference && draft.content.pages) && <button disabled={chatDisabled}
            onClick={() => chat.retry(draft, context)}>대화 다시 시도</button>}
        </>}
        {chat.undo && <button onClick={chat.undo}>AI 수정 취소</button>}
        <form onSubmit={event => { event.preventDefault(); send(message) }}>
          <textarea rows={1} aria-label="메시지" placeholder="메시지 입력" value={message} onChange={event => setMessage(event.target.value)} />
          {chat.pending ? <button type="button" aria-label="중단" onClick={chat.stop}><Square size={16} /></button>
            : <button aria-label="보내기" disabled={chatDisabled || !message.trim()}><ArrowUp size={21} /></button>}
        </form>
      </section>
      <section className="document-canvas" aria-label="직접 편집">
        {draft.content.questions
          ? <QuestionEditor historyTarget={historyTarget} key={editorKey} content={draft.content} onChange={chat.edit} lockedIds={chat.lockedIds} onSelectionChange={chat.select} />
          : <DocumentEditor variant="document" historyTarget={historyTarget} key={editorKey} content={draft.content} onChange={chat.edit} lockedIds={chat.lockedIds} onSelectionChange={chat.select}
              onSelectImage={selectImage} resolveAssetUrl={resolveAssetUrl} />}
      </section>
    </div>
  </main>
}

export function DocumentList() {
  const { navigate } = useContext(WorkspaceContext)
  const [pageNumber, setPage] = useListPage('documents')
  const [result, setResult] = useState(null)
  const [retry, setRetry] = useState(0)
  useEffect(() => {
    const controller = new AbortController()
    getPage('/api/documents', pageNumber, controller.signal).then(page => {
      if (controller.signal.aborted) return
      if (pageNumber > Math.max(1, page.totalPages)) setPage(Math.max(1, page.totalPages))
      else setResult(page)
    }).catch(error => {
      if (!controller.signal.aborted) setResult({ error: error.message })
    })
    return () => controller.abort()
  }, [pageNumber, retry, setPage])

  function openDocument(id) {
    navigate({ screen: 'document', id, documentSessionId: crypto.randomUUID() })
  }

  return <main className="career-library-content">
    <div className="career-library-heading">
      <h1>내 문서</h1>
      <button className="button-primary" onClick={() => openDocument(null)}>새 문서 만들기</button>
    </div>
    <DocumentCardGrid label="내 문서 목록" loadingTitle="문서를 불러오고 있어요."
      emptyTitle="아직 저장한 문서가 없어요." result={result} pageNumber={pageNumber}
      typeLabels={documentTypes} onOpen={item => openDocument(item.documentId)}
      onRetry={() => { setResult(null); setRetry(retry + 1) }}
      onChangePage={number => { setResult(null); setPage(number) }}
      renderActions={item => (
        <button type="button" aria-label={`${item.title} 열기`} title="열기"
          onClick={() => openDocument(item.documentId)}>
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12h14m-6-6 6 6-6 6" /></svg>
        </button>
      )} />
  </main>
}

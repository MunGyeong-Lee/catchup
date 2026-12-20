import { apiFetch } from './apiFetch.js'
import { useEffect, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { guideBodyKey, restoreGuideDraft } from './careerRequests.js'
import { convertGridPage } from './freeformLayout.js'
import { FreeformPage } from './FreeformPage.jsx'
import { ImageContent } from './ImageEditor.jsx'
import ListPagination from './ListPagination.jsx'
import { plainText } from './richText.js'
import './DocumentHistory.css'

const reasons = { INITIAL: '최초 버전', MANUAL: '직접 저장', GENERATION: 'AI 생성', REGENERATION: 'AI 재생성', RESTORE: '복원' }

async function requestVersion(url, options) {
  const response = await apiFetch(url, { cache: 'no-store', ...options })
  const result = await response.json()
  if (!response.ok || !result.response) throw new Error(result.error_message || '버전 요청에 실패했어요.')
  return result.response
}

function VersionPreview({ documentId, draft }) {
  const [number, setNumber] = useState(1)
  const page = draft.template.pages[number - 1]
  const body = id => draft.bodies[guideBodyKey({ page_number: number, block_id: id })]
  function renderBlock(block, design) {
    const matches = entry => entry.page_number === number && entry.block_id === block.id
    const table = draft.tables?.find(matches)
    const image = draft.images?.find(matches)
    if (table) return <table><tbody>{[table.header, ...table.rows].map((row, index) =>
      <tr key={index}>{row.map((cell, column) => <td key={column}>{cell}</td>)}</tr>)}</tbody></table>
    if (image) return <ImageContent design={design} sourceUrl={`/api/documents/${documentId}/images/${image.image_id}`} />
    const value = body(block.id)
    if (value != null && value !== plainText(design.content ?? [])) return <span>{value}</span>
  }
  return (
    <section className="version-preview" aria-label="저장한 문서">
      <h3>{draft.template.title}</h3>
      {draft.template.pages.length > 1 && <ListPagination label="버전 문서 페이지" pageNumber={number}
        totalPages={draft.template.pages.length} onChange={setNumber} />}
      {page.blocks ? <div inert><FreeformPage page={convertGridPage(page)} renderContent={renderBlock} /></div>
        : <article><strong>{draft.pageEdits[number].question}</strong>
          {page.paragraphs.map(id => <p key={id}>{body(id)}</p>)}</article>}
    </section>
  )
}

function HistoryDialog({ documentId, updatedAt, dirty, onRestore, onClose }) {
  const dialog = useRef(null)
  const base = `/api/documents/${documentId}/versions`
  const [page, setPage] = useState(1)
  const [list, setList] = useState(null)
  const [selected, setSelected] = useState(null)
  const [detail, setDetail] = useState(null)
  const [error, setError] = useState('')
  const [confirm, setConfirm] = useState(false)
  const [restoring, setRestoring] = useState(false)
  const current = list?.pageNumber === 1 && list.items[0]?.version_id === selected

  useEffect(() => {
    const node = dialog.current
    node.showModal()
    return () => node.close()
  }, [])

  useEffect(() => {
    const controller = new AbortController()
    requestVersion(`${base}?page_number=${page}&page_size=10`, { signal: controller.signal })
      .then(result => {
        if (controller.signal.aborted) return
        setList(result)
        setSelected(result.items[0]?.version_id)
      })
      .catch(reason => { if (!controller.signal.aborted) setError(reason.message) })
    return () => controller.abort()
  }, [base, page])

  useEffect(() => {
    if (!selected) return
    const controller = new AbortController()
    requestVersion(`${base}/${selected}`, { signal: controller.signal })
      .then(result => { if (!controller.signal.aborted) setDetail(restoreGuideDraft(result)) })
      .catch(reason => { if (!controller.signal.aborted) setError(reason.message) })
    return () => controller.abort()
  }, [base, selected])

  function selectVersion(id) {
    setSelected(id)
    setDetail(null)
    setConfirm(false)
    setError('')
  }

  async function restore() {
    setRestoring(true)
    setError('')
    try {
      const result = await requestVersion(`${base}/${selected}/restore`, {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ expected_updated_at: updatedAt }),
      })
      onRestore(restoreGuideDraft(result))
      onClose()
    } catch (reason) {
      setError(reason.message)
      setRestoring(false)
    }
  }

  return (
    <dialog className="document-history" ref={dialog} aria-labelledby="history-title"
      onCancel={event => { event.preventDefault(); if (!restoring) onClose() }}>
      <header><h2 id="history-title">버전 이력</h2>
        <button type="button" disabled={restoring} onClick={onClose}>닫기</button></header>
      {error && <p role="alert">{error}</p>}
      <div className="history-content">
        <aside>
          {!list && !error && <p>이력을 불러오는 중…</p>}
          {list?.items.length === 0 && <p>저장된 버전이 없어요.</p>}
          {list?.items.map((item, index) =>
            <button type="button" key={item.version_id} aria-pressed={item.version_id === selected}
              disabled={restoring || item.version_id === selected} onClick={() => selectVersion(item.version_id)}>
              <strong>{page === 1 && !index && '최신 · '}{reasons[item.reason]}</strong>
              <span>{item.title}</span><small>{new Date(item.created_at).toLocaleString('ko-KR')}</small>
            </button>)}
          {list?.totalPages > 1 && <ListPagination label="버전 목록 페이지" pageNumber={page}
            totalPages={list.totalPages} pending={restoring}
            onChange={number => { selectVersion(null); setList(null); setPage(number) }} />}
        </aside>
        {detail ? <VersionPreview draft={detail} documentId={documentId} />
          : selected && !error && <p>문서를 불러오는 중…</p>}
      </div>
      <footer>
        {dirty ? <span>편집한 내용을 먼저 저장해야 복원할 수 있어요.</span>
          : <span>{confirm ? '이 버전으로 문서 전체를 복원할까요? 이후 버전도 이력에 남습니다.' : '복원하면 새 버전으로 저장됩니다.'}</span>}
        {confirm && <button type="button" disabled={restoring} onClick={() => setConfirm(false)}>취소</button>}
        <button type="button" className="button-large" disabled={!detail || current || dirty || restoring}
          onClick={confirm ? restore : () => setConfirm(true)}>{restoring ? '복원 중…' : confirm ? '복원 확인' : '이 버전 복원'}</button>
      </footer>
    </dialog>
  )
}

export default function DocumentHistory({ disabled, ...props }) {
  const [open, setOpen] = useState(false)
  return <>
    <button type="button" disabled={disabled} onClick={() => setOpen(true)}>버전 이력</button>
    {open && createPortal(<HistoryDialog {...props} onClose={() => setOpen(false)} />, document.body)}
  </>
}

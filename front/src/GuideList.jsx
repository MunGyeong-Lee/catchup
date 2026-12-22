import { useListPage } from './workspaceNavigation.js'
import { apiFetch } from './apiFetch.js'
import { useEffect, useRef, useState } from 'react'
import ListPagination from './ListPagination.jsx'
import { PageState } from './UiFeedback.jsx'
import { formatSourceCreatedAt } from './sourceDates.js'
import { templateDocumentTypes } from './templateDraft.js'
import './GuideList.css'

const GUIDE_PAGE_SIZE = 20

async function fetchGuidePage(pageNumber, signal) {
  const query = new URLSearchParams({ page_number: pageNumber, page_size: GUIDE_PAGE_SIZE })
  const response = await apiFetch(`/api/documents?${query}`, { signal, cache: 'no-store' })
  if (!response.ok) throw new Error('Guide list request failed')

  const payload = await response.json()
  const page = payload?.response
  if (payload?.error !== null || !Array.isArray(page?.items) || page.pageNumber !== pageNumber
    || !Number.isInteger(page.totalPages) || page.totalPages < 0) {
    throw new Error('Invalid guide page response')
  }
  return page
}

export default function GuideList({ active, revision, onRequestDelete, onOpenGuide }) {
  const [pageNumber, setPageNumber] = useListPage('guides')
  const [result, setResult] = useState(null)
  const [attempt, setAttempt] = useState(0)
  const [copying, setCopying] = useState(false)
  const [copyError, setCopyError] = useState('')
  async function copyGuide(guide, trigger) {
    setCopying(true)
    setCopyError('')
    try {
      const query = new URLSearchParams({ updated_at: guide.updated_at })
      const response = await apiFetch(`/api/documents/${guide.guid_id}/copies?${query}`, { method: 'POST' })
      if (!response.ok) throw new Error()
      const payload = await response.json()
      onOpenGuide(payload.response.guid_id, trigger)
    } catch {
      setCopyError('문서를 복제하지 못했어요. 목록을 새로 확인하고 다시 시도해 주세요.')
      setAttempt(value => value + 1)
    } finally {
      setCopying(false)
    }
  }
  const heading = useRef(null)
  const timeZone = localStorage.getItem('catchup.timeZone')

  useEffect(() => {
    heading.current?.focus()
  }, [revision])

  useEffect(() => {
    if (!active) return
    const controller = new AbortController()
    fetchGuidePage(pageNumber, controller.signal)
      .then(page => {
        if (controller.signal.aborted) return
        const lastPage = Math.max(1, page.totalPages)
        if (pageNumber > lastPage) {
          setResult(null)
          setPageNumber(lastPage)
          return
        }
        setResult({ page })
      })
      .catch(() => {
        if (!controller.signal.aborted) setResult({ failed: true })
      })
    return () => controller.abort()
  }, [active, pageNumber, attempt, revision, setPageNumber])

  const page = result?.page
  return (
    <main className="career-library-content guide-list" aria-labelledby="guide-list-heading">
      <div className="career-library-heading">
        <h1 id="guide-list-heading" ref={heading} tabIndex={-1}>내 문서</h1>
        <button className="button-primary" type="button" onClick={event => onOpenGuide(null, event.currentTarget)}>
          문서 만들기
        </button>
      </div>
      <p>제목을 열면 완성본 미리보기, 작성 가이드, 디자인 편집과 버전 이력을 확인할 수 있어요.</p>
      {copyError && <p role="alert">{copyError}</p>}
      {!result && <PageState kind="loading" title="문서를 불러오는 중이에요." />}
      {result?.failed && (
        <PageState kind="error" title="내 문서를 불러오지 못했어요.">
          <button type="button" onClick={() => {
            setResult(null)
            setAttempt(value => value + 1)
          }}>목록 다시 불러오기</button>
        </PageState>
      )}
      {page?.items.length === 0 && <PageState title="등록된 문서가 없어요." />}
      {page?.items.length > 0 && (
        <ul className="guide-list-items" aria-label="저장된 가이드">
          {page.items.map(guide => (
            <li key={guide.guid_id} className="guide-list-item">
              <div className="guide-list-title">
                <h2><button className="career-card-detail" type="button"
                  onClick={event => onOpenGuide(guide.guid_id, event.currentTarget)}>{guide.title}</button></h2>
                <span className="career-card-type">{templateDocumentTypes[guide.guid_type]}</span>
                {guide.status === 'DRAFT' && <span className="guide-list-status">작성 중</span>}
              </div>
              <time className="career-card-meta" dateTime={guide.updated_at}>
                {formatSourceCreatedAt(guide.updated_at, timeZone)}
              </time>
              <button type="button" disabled={copying} aria-label={`${guide.title} 복제`}
                onClick={event => copyGuide(guide, event.currentTarget)}>복제</button>
              <button className="button-danger-text" type="button" aria-label={`${guide.title} 삭제`}
                onClick={() => onRequestDelete(guide.guid_id, guide.title)}>삭제</button>
            </li>
          ))}
        </ul>
      )}
      {page?.totalPages > 1 && (
        <ListPagination label="내 문서 페이지" pageNumber={pageNumber} totalPages={page.totalPages}
          onChange={nextPage => {
            setResult(null)
            setPageNumber(nextPage)
          }} />
      )}
    </main>
  )
}

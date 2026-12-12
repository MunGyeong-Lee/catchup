import { useEffect, useRef, useState } from 'react'
import CareerLibraryHeader from './CareerLibraryHeader.jsx'
import ListPagination from './ListPagination.jsx'
import { formatSourceCreatedAt } from './sourceDates.js'
import { templateDocumentTypes } from './templateDraft.js'
import './GuideList.css'

const GUIDE_PAGE_SIZE = 20

async function fetchGuidePage(pageNumber, signal) {
  const query = new URLSearchParams({ page_number: pageNumber, page_size: GUIDE_PAGE_SIZE })
  const response = await fetch(`/api/documents?${query}`, { signal, cache: 'no-store' })
  if (!response.ok) throw new Error('Guide list request failed')

  const payload = await response.json()
  const page = payload?.response
  if (payload?.error !== null || !Array.isArray(page?.items) || page.pageNumber !== pageNumber
    || !Number.isInteger(page.totalPages) || page.totalPages < 0) {
    throw new Error('Invalid guide page response')
  }
  return page
}

export default function GuideList({ active, revision, onRequestDelete, onOpenGuide, onBack }) {
  const [pageNumber, setPageNumber] = useState(1)
  const [result, setResult] = useState(null)
  const [attempt, setAttempt] = useState(0)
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
  }, [active, pageNumber, attempt, revision])

  const page = result?.page
  return (
    <div className="career-library">
      <CareerLibraryHeader />
      <main className="career-library-content guide-list" aria-labelledby="guide-list-heading">
        <div className="career-library-heading">
          <h1 id="guide-list-heading" ref={heading} tabIndex={-1}>가이드 목록</h1>
          <button className="guide-list-back" type="button" onClick={onBack}>보관함으로</button>
        </div>
        {!result && <p role="status">가이드를 불러오는 중이에요.</p>}
        {result?.failed && (
          <div className="career-empty">
            <p role="alert">가이드 목록을 불러오지 못했어요.</p>
            <button type="button" onClick={() => {
              setResult(null)
              setAttempt(value => value + 1)
            }}>목록 다시 불러오기</button>
          </div>
        )}
        {page?.items.length === 0 && <div className="career-empty"><h2>등록된 가이드가 없어요.</h2></div>}
        {page?.items.length > 0 && (
          <ul className="guide-list-items" aria-label="저장된 가이드">
            {page.items.map(guide => (
              <li key={guide.guid_id} className="guide-list-item">
                <h2><button className="career-card-detail" type="button"
                  onClick={event => onOpenGuide(guide.guid_id, event.currentTarget)}>{guide.title}</button></h2>
                <span className="career-card-type">{templateDocumentTypes[guide.guid_type]}</span>
                {guide.status === 'DRAFT' && <span className="guide-list-status">작성 중</span>}
                <button type="button" className="guide-list-back" aria-label={`${guide.title} 삭제`}
                  onClick={() => onRequestDelete(guide.guid_id, guide.title)}>삭제</button>
                <time className="career-card-meta" dateTime={guide.updated_at}>
                  {formatSourceCreatedAt(guide.updated_at, timeZone)}
                </time>
              </li>
            ))}
          </ul>
        )}
        {page?.totalPages > 1 && (
          <ListPagination label="가이드 목록 페이지" pageNumber={pageNumber} totalPages={page.totalPages}
            onChange={nextPage => {
              setResult(null)
              setPageNumber(nextPage)
            }} />
        )}
      </main>
    </div>
  )
}

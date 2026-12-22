import { useListPage } from './workspaceNavigation.js'
import { apiFetch } from './apiFetch.js'
import { useEffect, useState } from 'react'
import ListPagination from './ListPagination.jsx'
import { PageState } from './UiFeedback.jsx'
import { formatSourceCreatedAt } from './sourceDates.js'
import { templateDocumentTypes } from './templateDraft.js'

const TEMPLATE_PAGE_SIZE = 9

async function fetchTemplatePage(pageNumber, signal) {
  const query = new URLSearchParams({ page_number: pageNumber, page_size: TEMPLATE_PAGE_SIZE })
  const response = await apiFetch(`/api/templates?${query}`, { signal, cache: 'no-store' })
  if (!response.ok) throw new Error('Template list request failed')

  const payload = await response.json()
  const page = payload?.response
  if (payload?.error !== null || !Array.isArray(page?.items)
    || page.pageNumber !== pageNumber || !Number.isInteger(page.totalPages) || page.totalPages < 0) {
    throw new Error('Invalid template page response')
  }
  return page
}

export default function TemplateList({ timeZone, onOpenTemplate, onRequestDelete, revision }) {
  const [pageNumber, setPageNumber] = useListPage('templates')
  const [page, setPage] = useState(null)
  const [retry, setRetry] = useState(0)
  const [failed, setFailed] = useState(false)

  useEffect(() => {
    const controller = new AbortController()
    fetchTemplatePage(pageNumber, controller.signal)
      .then(result => {
        if (controller.signal.aborted) return

        const lastPage = Math.max(1, result.totalPages)
        if (pageNumber > lastPage) {
          setPage(null)
          setPageNumber(lastPage)
          return
        }
        setPage(result)
        setFailed(false)
      })
      .catch(() => {
        if (!controller.signal.aborted) setFailed(true)
      })
    return () => controller.abort()
  }, [pageNumber, retry, revision, setPageNumber])

  const listError = failed && (
    <PageState kind="error" title="템플릿을 불러오지 못했어요.">
      <button type="button" onClick={() => {
        setFailed(false)
        setRetry(previous => previous + 1)
      }}>목록 다시 불러오기</button>
    </PageState>
  )

  if (!page) return listError || <PageState kind="loading" title="템플릿을 불러오는 중이에요." />

  if (page.items.length === 0) {
    return <PageState title="등록된 템플릿이 없어요." />
  }

  return (
    <>
      {listError}
      <ul className="career-card-grid" aria-label="템플릿 목록">
        {page.items.map(template => (
          <li key={template.template_id}>
            <article className="career-card">
              <span className="career-card-type">{templateDocumentTypes[template.document_type]}</span>
              <h2>
                <button className="career-card-detail" type="button"
                  onClick={event => onOpenTemplate(template.template_id, event.currentTarget)}>{template.title}</button>
              </h2>
              <div className="career-card-footer">
                <time className="career-card-meta" dateTime={template.created_at}>
                  {formatSourceCreatedAt(template.created_at, timeZone)}
                </time>
                <div className="career-card-actions">
                  <button type="button" data-action="delete" aria-label={`${template.title} 삭제`} aria-haspopup="dialog" title="삭제"
                    onClick={event => onRequestDelete(template.template_id, template.title, event.currentTarget)}>
                    <svg viewBox="0 0 24 24" aria-hidden="true">
                      <path d="M4 7h16M9 7V4h6v3m3 0-1 13H7L6 7m4 4v5m4-5v5" />
                    </svg>
                  </button>
                </div>
              </div>
            </article>
          </li>
        ))}
      </ul>
      {page.totalPages > 1 && (
        <ListPagination label="템플릿 목록 페이지" pageNumber={pageNumber} totalPages={page.totalPages}
          onChange={nextPage => {
            setPage(null)
            setPageNumber(nextPage)
          }} />
      )}
    </>
  )
}

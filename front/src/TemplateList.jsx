import { useEffect, useRef, useState } from 'react'
import ListPagination from './ListPagination.jsx'
import { formatSourceCreatedAt } from './sourceDates.js'
import { templateDocumentTypes } from './templateDraft.js'

const TEMPLATE_PAGE_SIZE = 9

async function fetchTemplatePage(pageNumber, signal) {
  const query = new URLSearchParams({ page_number: pageNumber, page_size: TEMPLATE_PAGE_SIZE })
  const response = await fetch(`/api/templates?${query}`, { signal, cache: 'no-store' })
  if (!response.ok) throw new Error('Template list request failed')

  const payload = await response.json()
  const page = payload?.response
  if (payload?.error !== null || !Array.isArray(page?.items)
    || page.page_number !== pageNumber || !Number.isInteger(page.total_pages) || page.total_pages < 0) {
    throw new Error('Invalid template page response')
  }
  return page
}

function TemplateMetadata({ template, timeZone }) {
  return (
    <>
      <span className="career-card-type">{templateDocumentTypes[template.document_type]}</span>
      <time className="career-card-meta" dateTime={template.created_at}>
        {formatSourceCreatedAt(template.created_at, timeZone)}
      </time>
    </>
  )
}

function TemplateSummary({ template, timeZone, onClose }) {
  const dialog = useRef(null)

  useEffect(() => {
    dialog.current.showModal()
  }, [])

  return (
    <dialog ref={dialog} aria-labelledby="template-summary-title" onClose={onClose}>
      <h2 id="template-summary-title">{template.title}</h2>
      <TemplateMetadata template={template} timeZone={timeZone} />
      <p>템플릿 번호 {template.template_id}</p>
      <form method="dialog">
        <button type="submit">닫기</button>
      </form>
    </dialog>
  )
}

export default function TemplateList({ timeZone }) {
  const [pageNumber, setPageNumber] = useState(1)
  const [page, setPage] = useState(null)
  const [retry, setRetry] = useState(0)
  const [failed, setFailed] = useState(false)
  const [selectedTemplate, setSelectedTemplate] = useState(null)

  useEffect(() => {
    const controller = new AbortController()
    fetchTemplatePage(pageNumber, controller.signal)
      .then(result => {
        if (controller.signal.aborted) return

        const lastPage = Math.max(1, result.total_pages)
        if (pageNumber > lastPage) {
          setPageNumber(lastPage)
          return
        }
        setPage(result)
      })
      .catch(() => {
        if (!controller.signal.aborted) setFailed(true)
      })
    return () => controller.abort()
  }, [pageNumber, retry])

  if (failed) {
    return (
      <div className="career-empty">
        <p role="alert">템플릿을 불러오지 못했어요.</p>
        <button type="button" onClick={() => {
          setFailed(false)
          setRetry(previous => previous + 1)
        }}>목록 다시 불러오기</button>
      </div>
    )
  }

  if (!page) return <p role="status">템플릿을 불러오는 중이에요.</p>

  if (page.items.length === 0) {
    return <div className="career-empty"><h2>등록된 템플릿이 없어요.</h2></div>
  }

  return (
    <>
      <ul className="career-card-grid" aria-label="템플릿 목록">
        {page.items.map(template => (
          <li key={template.template_id}>
            <article className="career-card">
              <h2>
                <button className="career-card-detail" type="button" aria-haspopup="dialog"
                  onClick={() => setSelectedTemplate(template)}>{template.title}</button>
              </h2>
              <TemplateMetadata template={template} timeZone={timeZone} />
            </article>
          </li>
        ))}
      </ul>
      {page.total_pages > 1 && (
        <ListPagination label="템플릿 목록 페이지" pageNumber={pageNumber} totalPages={page.total_pages}
          onChange={nextPage => {
            setPage(null)
            setPageNumber(nextPage)
          }} />
      )}
      {selectedTemplate && (
        <TemplateSummary template={selectedTemplate} timeZone={timeZone} onClose={() => setSelectedTemplate(null)} />
      )}
    </>
  )
}

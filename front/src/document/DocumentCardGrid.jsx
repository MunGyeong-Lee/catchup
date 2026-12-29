import ListPagination from '../ListPagination.jsx'
import { PageState } from '../UiFeedback.jsx'
import '../SourceList.css'

export default function DocumentCardGrid({
  label, loadingTitle, emptyTitle, result, pageNumber, onChangePage, onRetry,
  typeLabels, onOpen, renderActions, pending = false,
}) {
  if (!result) return <PageState kind="loading" title={loadingTitle} />
  if (result.error) return (
    <PageState kind="error" title={result.error}>
      <button type="button" disabled={pending} onClick={onRetry}>다시 시도</button>
    </PageState>
  )
  if (!result.items.length) return <PageState title={emptyTitle} />

  return <>
    <ul className="career-card-grid" aria-label={label}>
      {result.items.map(item => (
        <li key={item.documentId ?? item.templateId}>
          <article className="career-card">
            <span className="career-card-type" data-type={item.documentType}>{typeLabels[item.documentType]}</span>
            <div className="career-card-title">
              <h2>
                <button type="button" className="career-card-detail" disabled={pending}
                  onClick={() => onOpen(item)}>{item.title}</button>
              </h2>
            </div>
            <div className="career-card-footer">
              {item.updatedAt && <time className="career-card-meta" dateTime={item.updatedAt}>
                {new Date(item.updatedAt).toLocaleDateString('ko-KR')}
              </time>}
              {renderActions && <div className="career-card-actions">{renderActions(item)}</div>}
            </div>
          </article>
        </li>
      ))}
    </ul>
    {result.totalPages > 1 && <ListPagination label={label} pageNumber={pageNumber}
      totalPages={result.totalPages} pending={pending} onChange={onChangePage} />}
  </>
}

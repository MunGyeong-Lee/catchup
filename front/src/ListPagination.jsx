export default function ListPagination({ label, pageNumber, totalPages, pending = false, onChange }) {
  const firstPage = Math.max(1, Math.min(pageNumber - 1, totalPages - 2))
  const visiblePages = Array.from({ length: Math.min(3, totalPages) }, (_, index) => firstPage + index)

  return (
    <nav aria-label={label} className="career-pagination">
      <button type="button" aria-label="이전 페이지" disabled={pending || pageNumber === 1}
        onClick={() => onChange(pageNumber - 1)}>«</button>
      {visiblePages.map(page => (
        <button key={page} type="button" aria-label={`${page} 페이지`}
          aria-current={page === pageNumber ? 'page' : undefined} disabled={pending}
          onClick={() => { if (page !== pageNumber) onChange(page) }}>
          {page}
        </button>
      ))}
      <button type="button" aria-label="다음 페이지" disabled={pending || pageNumber === totalPages}
        onClick={() => onChange(pageNumber + 1)}>»</button>
    </nav>
  )
}

// Document and chat consumers receive IDs only. Resolve current content under the signed-in owner.
export function guideSaved(sourceId, referenceIds, companyId, requestReview) {
  const detail = { sourceId, referenceIds: [...referenceIds], companyId }
  window.dispatchEvent(new CustomEvent('catchup:guide-saved', { detail }))
  if (requestReview) window.dispatchEvent(new CustomEvent('catchup:guide-review', { detail }))
}

// Recheck consent per document after presenting the proposed change and any chat conflict.
export function canApplyGuide(documentId, approvedDocumentIds, conflict, confirmed) {
  return approvedDocumentIds.includes(documentId) && (!conflict || confirmed === true)
}

import { apiFetch } from '../../apiFetch.js'

export const documentTypes = {
  RESUME: '이력서', CAREER_DESCRIPTION: '경력기술서', PORTFOLIO: '포트폴리오', COVER_LETTER: '자기소개서',
}

export function createDraft(documentType = 'RESUME') {
  const content = documentType === 'COVER_LETTER'
    ? { schemaVersion: 1, questions: [] }
    : { schemaVersion: 1, pages: [{ pageId: crypto.randomUUID(), blocks: [] }] }
  return { documentType, title: documentTypes[documentType], content, sourceIds: [], templateId: null }
}

// The server replaces temporary asset IDs, keeping page and block IDs stable.
export function mergeSavedDocument(submitted, current, saved) {
  if (current === submitted) return saved
  const replacements = new Map()
  const savedBlocks = new Map(saved.content.pages?.flatMap(page => page.blocks.map(block => [block.blockId, block])))
  for (const page of submitted.content.pages ?? []) {
    for (const block of page.blocks) {
      const id = savedBlocks.get(block.blockId)?.assetId
      if (id && submitted.images?.[block.assetId]) replacements.set(block.assetId, id)
    }
  }
  const images = { ...current.images }
  for (const id of replacements.keys()) delete images[id]
  const content = !replacements.size ? current.content : {
    ...current.content,
    pages: current.content.pages.map(page => ({
      ...page,
      blocks: page.blocks.map(block => replacements.has(block.assetId)
        ? { ...block, assetId: replacements.get(block.assetId) } : block),
    })),
  }
  return { ...current, documentId: saved.documentId, revision: saved.revision, updatedAt: saved.updatedAt,
    content, images: Object.keys(images).length ? images : undefined }
}

export function toggleSource(sourceIds, source, sources) {
  const { sourceId, sourceType } = source
  if (sourceIds.includes(sourceId)) return sourceIds.filter(id => id !== sourceId)
  if (['GUIDE', 'TARGET_COMPANY'].includes(sourceType) &&
    sources.some(item => item.sourceType === sourceType && sourceIds.includes(item.sourceId))) {
    return sourceIds
  }
  return [...sourceIds, sourceId]
}

export async function requestData(path, options) {
  const response = await apiFetch(path, { cache: 'no-store', ...options })
  const payload = await response.json().catch(() => null)
  if (response.status === 409) throw new Error('다른 곳에서 변경된 문서예요. 편집 내용을 복사한 뒤 다시 열어 주세요.')
  const data = payload?.response ?? payload?.data
  if (!response.ok || payload?.error || !data) {
    throw new Error(payload?.error_message || '요청을 처리하지 못했어요. 다시 시도해 주세요.')
  }
  return data
}

export async function getPage(path, number, signal) {
  const page = await requestData(path + '?page_number=' + number + '&page_size=20', { signal })
  if (!Array.isArray(page.items) || page.pageNumber !== number || !Number.isInteger(page.totalPages)) {
    throw new Error('목록 응답을 확인해 주세요.')
  }
  return page
}

export async function getOptions(path, signal) {
  const first = await getPage(path, 1, signal)
  const items = [...first.items]
  for (let number = 2; number <= first.totalPages; number++) {
    items.push(...(await getPage(path, number, signal)).items)
  }
  return items
}

export async function requestDocument(documentId, options, copy = false) {
  const path = '/api/documents' + (documentId ? '/' + documentId : '') + (copy ? '/copies' : '')
  const data = await requestData(path, options)
  if (!data.documentId || (documentId && !copy && documentId !== data.documentId) || !Number.isInteger(data.revision)
    || !documentTypes[data.documentType] || !Array.isArray(data.sourceIds) || typeof data.title !== 'string'
    || data.content?.schemaVersion !== 1
    || !Array.isArray(data.documentType === 'COVER_LETTER' ? data.content.questions : data.content.pages)) {
    throw new Error('문서 응답을 확인해 주세요.')
  }
  return data
}

export function saveDocument({ documentId, revision, title, documentType, content, sourceIds, templateId, images }, copy) {
  const json = JSON.stringify({ title: title.trim(), content, sourceIds, templateId, ...(documentId ? { revision } : { documentType }) })
  const method = documentId && !copy ? 'PUT' : 'POST'
  const ids = new Set(content.pages?.flatMap(page => page.blocks.map(block => block.assetId)).filter(id => images?.[id]))
  if (!ids.size) return requestDocument(documentId, { method, headers: { 'Content-Type': 'application/json' }, body: json }, copy)
  const body = new FormData()
  body.append('document', new Blob([json], { type: 'application/json' }))
  for (const id of ids) body.append(id, images[id])
  return requestDocument(documentId, { method, body }, copy)
}

export async function deleteDocument({ documentId, revision }) {
  const response = await apiFetch('/api/documents/' + documentId + '?revision=' + revision, { method: 'DELETE' })
  if (response.status === 409) throw new Error('다른 곳에서 변경된 문서예요. 다시 열어 주세요.')
  if (!response.ok || (await response.json()).error !== null) throw new Error('문서를 삭제하지 못했어요.')
}

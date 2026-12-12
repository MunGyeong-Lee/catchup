import { isParagraphTemplate, restoreTemplateDraft } from './templateDraft.js'

function restoreMaterials(materials) {
  return { materialList: materials?.source_ids.map(sourceId => ({ sourceId })) ?? [],
    directMaterial: materials?.direct_input }
}

export function restoreGuideDraft(guide) {
  const template = restoreTemplateDraft({
    document_type: guide.guid_type,
    title: guide.title,
    structure: guide.template_structure,
  })
  const paragraphMode = isParagraphTemplate(template.documentType)
  const pageEdits = Object.fromEntries(guide.pages.map(page => [
    page.page_number,
    paragraphMode ? {
      question: page.question,
      ...restoreMaterials(page.materials),
      guidelines: page.guidelines,
      paragraphs: Object.fromEntries(page.paragraphs.map(paragraph => [paragraph.paragraph_id, paragraph.guidelines])),
    } : {
      blocks: Object.fromEntries(page.blocks.map(block => [block.block_id, {
        ...restoreMaterials(block.materials),
        styleSource: block.writing_style?.source_id == null ? null : { sourceId: block.writing_style.source_id },
        directStyle: block.writing_style?.direct_input,
        example: block.example,
      }])),
    },
  ]))
  return { template, pageEdits }
}

export async function fetchGuideDraft(guideId, signal) {
  const response = await fetch(`/api/documents/${encodeURIComponent(guideId)}`, { signal, cache: 'no-store' })
  const body = await response.json()
  if (response.status === 404 && body.error === 'GUID_NOT_FOUND') return null
  if (!response.ok || body.error !== null || !body.response) throw new Error('Guide detail failed')
  return restoreGuideDraft(body.response)
}

function materialsPayload({ materialList = [], directMaterial } = {}) {
  if (!materialList.length && directMaterial === undefined) return undefined
  return { source_ids: materialList.map(source => source.sourceId), direct_input: directMaterial }
}

function writingStylePayload({ styleSource, directStyle } = {}) {
  if (!styleSource && directStyle === undefined) return undefined
  return { source_id: styleSource?.sourceId, direct_input: directStyle }
}

export function buildGuideUpdateRequest(template, title, pageEdits) {
  const paragraphMode = isParagraphTemplate(template.documentType)
  return {
    guid_type: template.documentType,
    title: title.trim(),
    pages: template.pages.map((page, pageIndex) => {
      const pageNumber = pageIndex + 1
      const edit = pageEdits[pageNumber] ?? {}
      return paragraphMode ? {
        page_number: pageNumber,
        question: edit.question,
        materials: materialsPayload(edit),
        guidelines: edit.guidelines,
        paragraphs: page.paragraphs.map(paragraphId => ({
          paragraph_id: paragraphId,
          guidelines: edit.paragraphs?.[paragraphId] ?? '',
        })),
      } : {
        page_number: pageNumber,
        blocks: page.blocks.map(block => {
          const settings = edit.blocks?.[block.id]
          return {
            block_id: block.id,
            materials: materialsPayload(settings),
            writing_style: writingStylePayload(settings),
            example: settings?.example,
          }
        }),
      }
    }),
  }
}

export function buildGuideRequest(templateId, template, title, pageEdits) {
  return { ...buildGuideUpdateRequest(template, title, pageEdits), template_id: templateId }
}

export function guideDraftKey(template, title, pageEdits) {
  // The controls display omitted, null and empty text identically.
  return JSON.stringify(buildGuideUpdateRequest(template, title, pageEdits), (key, value) => {
    if (key === 'materials') {
      if (!value?.source_ids.length && !value?.direct_input) return undefined
      return { source_ids: value.source_ids, direct_input: value.direct_input || undefined }
    }
    if (key === 'writing_style') {
      if (value?.source_id == null && !value?.direct_input) return undefined
      return { source_id: value.source_id, direct_input: value.direct_input || undefined }
    }
    return typeof value === 'string' && value === '' || value === null ? undefined : value
  })
}

export async function deleteGuide(guideId) {
  const fallback = '가이드를 삭제하지 못했어요. 다시 시도해 주세요.'
  let response
  let body
  try {
    response = await fetch(`/api/documents/${encodeURIComponent(guideId)}`, { method: 'DELETE' })
    body = await response.json()
  } catch {
    throw new Error(fallback)
  }
  if (response.status !== 200 || body?.error !== null || body.response !== null) {
    throw new Error(body?.error_message || fallback)
  }
}

export async function saveGuideUpdate(guideId, payload) {
  const response = await fetch(`/api/documents/${encodeURIComponent(guideId)}`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(payload),
  })
  const body = await response.json()
  if (response.status !== 200 || body.error !== null || body.response !== null) {
    throw Object.assign(new Error(body.error_message || '가이드를 저장하지 못했어요. 다시 시도해 주세요.'), {
      fieldErrors: body.field_errors ?? {},
    })
  }
}

export async function fetchSourcePage(pageNumber, sourceType, signal) {
  const query = new URLSearchParams({ page_number: pageNumber, page_size: 9 })
  if (sourceType) query.set('sourceType', sourceType)
  const response = await fetch(`/api/sources?${query}`, {
    signal, cache: 'no-store',
  })
  if (!response.ok) throw new Error('Source list failed')
  const payload = await response.json()
  if (payload.error !== null || !Array.isArray(payload.response?.items)) throw new Error('Invalid list response')
  return payload.response
}

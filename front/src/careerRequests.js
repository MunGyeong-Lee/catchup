import { apiFetch } from './apiFetch.js'
import { isParagraphTemplate, restoreTemplateDraft } from './templateDraft.js'

function restoreMaterials(materials) {
  return { materialList: materials?.source_ids.map(sourceId => ({ sourceId })) ?? [],
    ...(materials?.company_id && { company: { sourceId: materials.company_id },
      recommendedIds: materials.recommended_ids, excludedIds: materials.excluded_source_ids }),
    directMaterial: materials?.direct_input }
}

export function restoreGuideDraft(guide) {
  const template = restoreTemplateDraft({
    document_type: guide.guid_type,
    title: guide.title,
    structure: guide.template_structure,
    writing_settings: guide.writing_settings,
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
  const bodies = Object.fromEntries((guide.bodies ?? []).map(body => [guideBodyKey(body), body.content]))
  return { template, pageEdits, bodies, updatedAt: guide.updated_at,
    ...(guide.document_copy && { documentCopy: true, changedFacts: guide.changed_facts ?? {} }),
    ...(guide.tables && { tables: guide.tables }), ...(guide.images && { images: guide.images }) }
}

export async function fetchGuideDraft(guideId, signal) {
  const response = await apiFetch(`/api/documents/${encodeURIComponent(guideId)}`, { signal, cache: 'no-store' })
  const body = await response.json()
  if (response.status === 404 && body.error === 'GUID_NOT_FOUND') return null
  if (!response.ok || body.error !== null || !body.response) throw new Error('Guide detail failed')
  return restoreGuideDraft(body.response)
}

function materialsPayload({ materialList = [], directMaterial, company, recommendedIds, excludedIds } = {}) {
  if (!company && !materialList.length && directMaterial === undefined) return undefined
  return { source_ids: materialList.map(source => source.sourceId), direct_input: directMaterial,
    ...(company && { company_id: company.sourceId, recommended_ids: recommendedIds, excluded_source_ids: excludedIds }) }
}

function writingStylePayload({ styleSource, directStyle } = {}) {
  if (!styleSource && directStyle === undefined) return undefined
  return { source_id: styleSource?.sourceId, direct_input: directStyle }
}

export function buildGuideUpdateRequest(template, title, pageEdits) {
  const paragraphMode = isParagraphTemplate(template.documentType)
  return {
    guid_type: template.documentType,
    ...(template.writing?.overrides && { writing_settings: template.writing.overrides }),
    ...(template.writing?.refresh?.length && { refresh_references: template.writing.refresh }),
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
    if (key === 'writing_settings') return JSON.stringify(value)
    if (key === 'materials') {
      if (value?.company_id) return value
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
    response = await apiFetch(`/api/documents/${encodeURIComponent(guideId)}`, { method: 'DELETE' })
    body = await response.json()
  } catch {
    throw new Error(fallback)
  }
  if (response.status !== 200 || body?.error !== null || body.response !== null) {
    throw new Error(body?.error_message || fallback)
  }
}

export async function saveGuideUpdate(guideId, payload) {
  const response = await apiFetch(`/api/documents/${encodeURIComponent(guideId)}`, {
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
  const response = await apiFetch(`/api/sources?${query}`, {
    signal, cache: 'no-store',
  })
  if (!response.ok) throw new Error('Source list failed')
  const payload = await response.json()
  if (payload.error !== null || !Array.isArray(payload.response?.items)) throw new Error('Invalid list response')
  return payload.response
}

export function guideBodyKey(target) {
  return `${target.page_number}:${target.block_id ?? target.paragraph_id}`
}

export async function saveGuideBodies(guideId, guidType, updatedAt, bodies, designs = {}) {
  const withDesign = Object.keys(designs).length > 0
  const path = withDesign ? 'design' : 'bodies'
  const response = await apiFetch(`/api/documents/${encodeURIComponent(guideId)}/${path}`, {
    method: 'PATCH',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ ...(withDesign ? { designs } : { guid_type: guidType }), expected_updated_at: updatedAt, bodies }),
  })
  const body = await response.json()
  const savedAt = body?.response?.updated_at
  if (response.status !== 200 || body?.error !== null || typeof savedAt !== 'string' || !savedAt) {
    throw Object.assign(new Error(body?.error_message || '본문을 저장하지 못했어요. 다시 시도해 주세요.'), {
      fieldErrors: body?.field_errors ?? {},
    })
  }
  return savedAt
}

export async function requestGuideGeneration(guideId, target, regeneration, layoutOptions = {}) {
  const fallback = '생성 요청의 접수 여부를 확인하지 못했어요.'
  let response
  try {
    response = await apiFetch(`/api/documents/${encodeURIComponent(guideId)}/generation-jobs`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        ...(regeneration ?? (target ? { scope: 'SELECTED', targets: [target] } : { scope: 'ALL' })),
        ...layoutOptions,
      }),
    })
  } catch {
    throw new Error(fallback)
  }
  const body = await response.json().catch(() => null)
  if (response.status === 403 && body?.error === 'AI_GENERATION_PLAN_ACCESS_REQUIRED') {
    throw new Error('ChatGPT 연결과 플랜 사용 권한을 확인해 주세요.')
  }
  if (response.status === 409 && body?.error === 'GENERATION_JOB_DUPLICATE') {
    throw new Error('같은 대상의 생성 요청이 이미 대기 중이거나 실행 중이에요.')
  }
  if (response.status === 409 && body?.error === 'COPY_SOURCE_CHANGED') {
    throw Object.assign(new Error(body.error_message), { reviewFacts: true })
  }
  const jobId = body?.response?.job_id
  if (response.status !== 202 || body?.error !== null || typeof jobId !== 'string' ||
      !/^[\da-f]{8}-(?:[\da-f]{4}-){3}[\da-f]{12}$/i.test(jobId)) {
    throw new Error(body?.error_message || fallback)
  }
  return jobId
}

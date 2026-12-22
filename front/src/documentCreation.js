import { apiFetch } from './apiFetch.js'
import { buildGuideRequest, requestGuideGeneration } from './careerRequests.js'
import { isParagraphTemplate, templateDocumentTypes } from './templateDraft.js'
import { requestWritingPlan } from './writingPlan.js'

export function starterTemplate(documentType) {
  const page = isParagraphTemplate(documentType) ? { id: 1, paragraphs: [1] } : {
    id: 1, orientation: 'PORTRAIT', blocks: [{
      id: 1, type: 'TEXT', title: '공통 설정', placement: { row: 1, column: 1, columnSpan: 12, rowSpan: 3 },
    }],
  }
  return { documentType, title: templateDocumentTypes[documentType], pages: [page] }
}

export function applyCommonMaterials(template, common, edits) {
  if (!Object.keys(common).length) return edits
  return Object.fromEntries(template.pages.map((page, index) => {
    const edit = edits[index + 1]
    if (page.paragraphs) return [index + 1, { ...common, ...edit }]
    return [index + 1, { blocks: Object.fromEntries(page.blocks.map(block =>
      [block.id, { ...(block.type === 'TEXT' && common), ...edit?.blocks?.[block.id] }])) }]
  }))
}

export function draftPayload(request, manual) {
  const page = request.pages[0]
  const fields = page.blocks ? page.blocks[0] : page
  return {
    guid_type: request.guid_type, title: request.title, writing_settings: request.writing_settings, manual,
    materials: fields.materials, writing_style: fields.writing_style, example: fields.example,
    question: page.question, guidelines: page.guidelines, paragraph: page.paragraphs?.[0].guidelines || undefined,
  }
}

// 한 문서의 동일 공고는 한 번만 분석한다. 빈 배열은 사용자가 모두 해제한 선택이다.
export async function selectCreationMaterials(request, edits, automatic, signal) {
  const matches = new Map()
  for (const page of request.pages) {
    const edit = edits[page.page_number]
    for (const position of page.blocks ?? [page]) {
      const settings = page.blocks ? edit?.blocks?.[position.block_id] : edit
      if (!settings) continue
      if (settings.materialList !== undefined) {
        position.materials ??= { source_ids: [] }
        continue
      }
      const companyId = settings.company?.sourceId
      if (!automatic || !companyId || settings.directMaterial !== undefined || settings.excludedIds?.length) continue
      if (!request.template_id) {
        position.materials = { company_id: companyId }
        continue
      }
      if (!matches.has(companyId)) {
        const response = await apiFetch('/api/documents/job-matches/' + companyId, {
          method: 'POST', body: new URLSearchParams({ blockTitle: '' }), signal,
        })
        const body = await response.json()
        if (!response.ok || !body.response?.matchList) {
          const message = response.status === 429 ? 'ChatGPT 사용 한도에 도달했어요.'
            : body.error === 'AI_CONNECTION_NOT_REGISTERED' ? 'ChatGPT 연결이 없어요.'
              : '공고를 분석하지 못했어요. 자동 추천을 끄거나 소재를 직접 선택해 주세요.'
          throw Object.assign(new Error(message), { fieldErrors: {} })
        }
        matches.set(companyId, body.response.matchList.slice(0, 3).map(source => source.sourceId))
      }
      position.materials = { company_id: companyId, source_ids: matches.get(companyId), recommended_ids: matches.get(companyId) }
    }
  }
}

export async function createDocument({ preferenceRevision, templateId, template, draftDesign, title, edits, designs, mode, automatic, signal }) {
  const request = buildGuideRequest(templateId, template, title, edits)
  const autoMaterials = automatic && mode !== 'MANUAL'
  await selectCreationMaterials(request, edits, autoMaterials, signal)
  const payload = templateId ? { ...request, designs } : draftPayload(request, mode === 'MANUAL')
  if (!templateId && mode !== 'MANUAL' && !isParagraphTemplate(template.documentType)) {
    Object.assign(payload, draftDesign)
  }
  payload.preference_revision = preferenceRevision
  payload.auto_materials = autoMaterials
  const response = await apiFetch(templateId ? '/api/documents' : '/api/documents/drafts', {
    method: 'POST', signal, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(payload),
  })
  const body = await response.json()
  const id = body.response?.guid_id
  if (response.status !== 201 || body.error !== null || !Number.isSafeInteger(id) || id < 1) {
    const message = response.status === 429 ? 'ChatGPT 사용 한도에 도달했어요.'
      : body.error === 'AI_CONNECTION_NOT_REGISTERED' ? 'ChatGPT 연결이 없어요.'
        : body.error_message || '문서를 저장하지 못했어요.'
    throw Object.assign(new Error(message), { fieldErrors: body.field_errors ?? {} })
  }
  return id
}

export async function prepareDocument(id, mode, signal, layoutOptions = {}) {
  let plan
  try {
    plan = await requestWritingPlan(id, 'POST', null, signal)
    if (!Object.keys(plan.sections).length) throw new Error('AI 작성 위치가 없어요. 작성 설정을 확인해 주세요.')
    if (mode === 'REVIEW') return { plan }
    await requestWritingPlan(id, 'PUT', plan, signal)
  } catch (error) {
    return { plan: { ...plan, error: error.message } }
  }
  signal.throwIfAborted()
  return { jobId: await requestGuideGeneration(id, null, null, layoutOptions) }
}

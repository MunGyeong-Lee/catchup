import { isParagraphTemplate } from './templateDraft.js'

function materialsPayload({ materialList = [], directMaterial } = {}) {
  if (!materialList.length && directMaterial === undefined) return undefined
  return { source_ids: materialList.map(source => source.sourceId), direct_input: directMaterial }
}

function writingStylePayload({ styleSource, directStyle } = {}) {
  if (!styleSource && directStyle === undefined) return undefined
  return { source_id: styleSource?.sourceId, direct_input: directStyle }
}

export function buildGuideRequest(templateId, template, title, pageEdits) {
  const paragraphMode = isParagraphTemplate(template.documentType)
  return {
    guid_type: template.documentType,
    template_id: templateId,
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

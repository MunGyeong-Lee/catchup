import { resolveField, writingMode } from './writingScopes.js'
import { writingAreas } from './writingAreas.js'

export const regenerationModes = {
  BODY: '본문만', DESIGN: '디자인만', BLOCKS: '블록만', ALL: '전체',
}

function generatedItems(block, areaId) {
  return (block.content ?? []).filter(item => item.areaId === areaId
    && (item.type === 'TEXT' || item.type === 'METRIC_CARD'))
}

export function ungeneratedAreas(block) {
  if (block?.mode !== 'AI') return []
  return writingAreas(block).filter(area => !generatedItems(block, area.id).length)
}

export function usesDesignPlan(template, referenceCount = 0) {
  const first = template.pages[0]?.design
  return template.pages.some(page => page.design) && (template.documentType === 'PORTFOLIO'
    || referenceCount > 0 || Boolean(first?.designBrief?.trim() || first?.designAnalysis?.trim()))
}

// Page-local IDs are not unique across a document. Keep both coordinates on every lock.
export function regenerationOptions(template, bodies, designMode = usesDesignPlan(template)) {
  const body = []
  const blocks = []
  template.pages.forEach((page, index) => {
    const pageNumber = index + 1
    page.paragraphs?.forEach((id, position) => {
      if (resolveField(template.writing, `p${page.id}_${id}`, 'ai').value === false) return
      const key = pageNumber + ':' + id
      if (bodies[key]?.trim()) body.push({ key, label: `${pageNumber}번 문항 · 문단 ${position + 1}`,
        target: { page_number: pageNumber, paragraph_id: id } })
    })
    page.blocks?.forEach((block, position) => {
      if (block.type !== 'TEXT' || resolveField(template.writing, 'b' + block.id, 'ai').value === false) return
      const key = pageNumber + ':' + block.id
      const label = `${pageNumber}페이지 · ${block.title || '블록 ' + (position + 1)}`
      const target = { page_number: pageNumber, block_id: block.id }
      if (!designMode) {
        if (bodies[key]?.trim()) body.push({ key, label, target })
        return
      }
      const design = page.design?.blocks[block.id]
      if (!design || writingMode(template.writing, block.id, design) !== 'AI') return
      let generated = false
      for (const area of writingAreas(design)) {
        const items = generatedItems(design, area.id)
        if (items.length) generated = true
        if (items.some(item => item.type === 'METRIC_CARD' || !item.role || item.role === 'body')) {
          body.push({ key: key + ':' + area.id, label: label + ' · ' + area.name, target, areaId: area.id })
        }
      }
      if (generated) blocks.push({ key, label, target })
    })
  })
  const firstDesign = template.pages[0]?.design
  const missingPlan = designMode && !(firstDesign?.commonStyle && typeof firstDesign.designAnalysis === 'string'
    && firstDesign.designAnalysis.trim())
  return { body, blocks, missingPlan }
}

export function regenerationRequest(mode, unlocked, instructions) {
  const fields = { regeneration_mode: mode, instructions: instructions.trim() }
  if (mode === 'ALL') return { ...fields, scope: 'ALL' }
  const targets = new Map()
  for (const { target, areaId } of unlocked) {
    const key = target.page_number + ':' + (target.block_id ?? target.paragraph_id)
    if (!targets.has(key)) targets.set(key, { ...target })
    if (areaId && mode === 'BODY') (targets.get(key).area_ids ??= []).push(areaId)
  }
  return { ...fields, scope: 'SELECTED', targets: [...targets.values()] }
}

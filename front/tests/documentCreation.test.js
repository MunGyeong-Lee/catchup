import assert from 'node:assert/strict'
import test from 'node:test'
import { applyCommonMaterials, draftPayload, selectCreationMaterials, starterTemplate } from '../src/documentCreation.js'
import { buildGuideRequest } from '../src/careerRequests.js'

test('keeps explicit exclusions and per-block choices over common recommendations', () => {
  const template = starterTemplate('RESUME')
  template.pages[0].blocks.push({ id: 2, type: 'TEXT' }, { id: 3, type: 'IMAGE_PLACEHOLDER' })
  const common = { company: { sourceId: 1 }, materialList: [{ sourceId: 3 }], recommendedIds: [3] }
  const local = { 1: { blocks: { 1: { materialList: [], recommendedIds: [], excludedIds: [3] } } } }
  const edits = applyCommonMaterials(template, common, local)
  const [first, second, image] = buildGuideRequest(4, template, '제목', edits).pages[0].blocks
  assert.deepEqual(first.materials.excluded_source_ids, [3])
  assert.deepEqual(first.materials.source_ids, [])
  assert.deepEqual(second.materials.recommended_ids, [3])
  assert.equal(image.materials, undefined)
})

test('retains manual questions, paragraph instructions and reference overrides without a template', () => {
  const template = starterTemplate('COVER_LETTER')
  template.writing = { overrides: { global: { references: [], rules: '요약' } } }
  const edits = { 1: { question: '동기', paragraphs: { 1: '세 문장' } } }
  const request = draftPayload(buildGuideRequest(null, template, template.title, edits), true)
  assert.equal(request.question, '동기')
  assert.equal(request.paragraph, '세 문장')
  assert.deepEqual(request.writing_settings.global.references, [])
  assert.equal(request.manual, true)
  assert.equal(request.title, '자기소개서')
})

test('distinguishes missing, cleared, manual and company-only materials before automatic assignment', async () => {
  const template = starterTemplate('RESUME')
  const select = async settings => {
    const edits = { 1: { blocks: { 1: settings } } }
    const request = buildGuideRequest(null, template, '이력서', edits)
    await selectCreationMaterials(request, edits, true)
    return draftPayload(request, false).materials
  }
  assert.equal(await select({}), undefined)
  assert.deepEqual(await select({ materialList: [] }), { source_ids: [] })
  assert.deepEqual(await select({ directMaterial: '수동' }), { source_ids: [], direct_input: '수동' })
  const company = { sourceId: 7 }
  assert.deepEqual(await select({ company }), { company_id: 7 })
  const excluded = await select({ company, materialList: [], excludedIds: [8] })
  assert.deepEqual(excluded.source_ids, [])
  assert.deepEqual(excluded.excluded_source_ids, [8])
})

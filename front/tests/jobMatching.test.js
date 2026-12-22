import test from 'node:test'
import assert from 'node:assert/strict'
import { buildGuideUpdateRequest } from '../src/careerRequests.js'

test('keeps exclusions even without selected materials and separates blocks from writing overrides', () => {
  const template = { documentType: 'RESUME', pages: [{ blocks: [{ id: 1 }, { id: 2 }] }],
    writing: { overrides: { b1: { references: [] } } } }
  const edits = { 1: { blocks: {
    1: { company: { sourceId: 8 }, excludedIds: [3], recommendedIds: [] },
    2: { materialList: [{ sourceId: 3 }] },
  } } }
  const request = buildGuideUpdateRequest(template, '문서', edits)
  assert.deepEqual(request.pages[0].blocks.map(block => block.materials), [
    { company_id: 8, excluded_source_ids: [3], recommended_ids: [], source_ids: [], direct_input: undefined },
    { source_ids: [3], direct_input: undefined },
  ])
  assert.deepEqual(request.writing_settings, template.writing.overrides)
})

test('preserves manual and accepted facts in cover letter questions without adding posting content', () => {
  const template = { documentType: 'COVER_LETTER', pages: [{ paragraphs: [1] }] }
  const edits = { 1: { company: { sourceId: 8, content: '회사 공고' }, materialList: [{ sourceId: 7 }, { sourceId: 3 }],
    recommendedIds: [3], excludedIds: [2], directMaterial: '수동' } }
  const request = buildGuideUpdateRequest(template, '문서', edits)
  assert.deepEqual(request.pages[0].materials, { company_id: 8, excluded_source_ids: [2], recommended_ids: [3],
    source_ids: [7, 3], direct_input: '수동' })
})

import assert from 'node:assert/strict'
import { test } from 'node:test'
import { regenerationOptions, regenerationRequest, ungeneratedAreas, usesDesignPlan } from '../src/regeneration.js'

const design = { mode: 'AI', areas: ['key', 'metric', 'heading', 'todo'].map(id => ({ id, name: id })),
  content: [
    { type: 'TEXT', text: 'fixed' },
    { type: 'TEXT', areaId: 'key', role: 'body', text: 'first' },
    { type: 'TEXT', areaId: 'key', role: 'body', text: 'second' },
    { type: 'METRIC_CARD', areaId: 'metric', items: [{ label: 'rate', value: '40%' }] },
    { type: 'TEXT', areaId: 'heading', role: 'heading', text: 'header' },
    { type: 'AREA', areaId: 'todo', name: 'to generate' },
  ] }
const page = { blocks: [{ id: 1, type: 'TEXT' }, { id: 2, type: 'TEXT' }, { id: 3, type: 'TABLE' }],
  design: { blocks: { 1: design, 2: { ...design, mode: 'MANUAL' }, 3: design } } }

test('only generated, writable areas are grouped by page and block for body regeneration', () => {
  const { body, blocks } = regenerationOptions({ documentType: 'PORTFOLIO', pages: [page, page] }, {})
  assert.deepEqual(body.map(item => item.areaId), ['key', 'metric', 'key', 'metric'])
  assert.deepEqual(ungeneratedAreas(design).map(area => area.id), ['todo'])
  assert.equal(blocks.length, 2)
  assert.deepEqual(regenerationRequest('BODY', body.slice(1), ' 간결하게 '), {
    regeneration_mode: 'BODY', scope: 'SELECTED', instructions: '간결하게', targets: [
      { page_number: 1, block_id: 1, area_ids: ['metric'] },
      { page_number: 2, block_id: 1, area_ids: ['key', 'metric'] },
    ],
  })
  assert.deepEqual(regenerationRequest('DESIGN', blocks, '').targets,
    [{ page_number: 1, block_id: 1 }, { page_number: 2, block_id: 1 }])
  assert.deepEqual(regenerationRequest('BLOCKS', blocks.slice(0, 1), '').targets, [{ page_number: 1, block_id: 1 }])
  assert.deepEqual(regenerationRequest('ALL', blocks, ''), { scope: 'ALL', regeneration_mode: 'ALL', instructions: '' })
})

test('legacy grid and paragraph documents preserve positions and expose only body editing', () => {
  const letter = regenerationOptions({ documentType: 'COVER_LETTER', pages: [{ paragraphs: [7, 11] }] },
    { '1:7': '문장', '1:11': '' })
  assert.deepEqual(letter.blocks, [])
  assert.deepEqual(regenerationRequest('BODY', letter.body, '').targets, [{ page_number: 1, paragraph_id: 7 }])
  const grid = regenerationOptions({ documentType: 'RESUME', pages: [page] }, { '1:1': '본문', '1:3': '표' })
  assert.deepEqual(grid.blocks, [])
  assert.deepEqual(regenerationRequest('BODY', grid.body, '').targets, [{ page_number: 1, block_id: 1 }])
})

test('resume and career guides only use design generation when requested', () => {
  for (const documentType of ['RESUME', 'CAREER_DESCRIPTION']) {
    const template = { documentType, pages: [page] }
    assert.equal(usesDesignPlan(template), false)
    assert.equal(usesDesignPlan(template, 1), true)
    assert.equal(usesDesignPlan({ documentType, pages: [{ blocks: [] }] }, 1), false)
    for (const field of ['designBrief', 'designAnalysis']) {
      const designedPage = { ...page, design: { ...page.design, [field]: '남색 강조' } }
      assert.equal(usesDesignPlan({ documentType, pages: [designedPage] }), true)
    }
  }
})

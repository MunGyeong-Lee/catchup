import assert from 'node:assert/strict'
import { test } from 'node:test'
import { buildGuideUpdateRequest, guideDraftKey, restoreGuideDraft, saveGuideUpdate } from '../src/careerRequests.js'

const grid = {
  guid_type: 'RESUME', title: '이력서',
  template_structure: { pages: [{ orientation: 'PORTRAIT', blocks: [
    { id: 3, type: 'TEXT', placement: { row: 1, column: 1, row_span: 1, column_span: 12 } },
  ] }] },
  pages: [{ page_number: 1, blocks: [{ block_id: 3, materials: { source_ids: [27], direct_input: '' },
    writing_style: { source_id: 41, direct_input: '' }, example: '' }] }],
}
const cover = {
  guid_type: 'COVER_LETTER', title: '자기소개서',
  template_structure: { pages: [{ heading_id: 1, paragraph_ids: [5, 2] }] },
  pages: [{ page_number: 1, question: '', guidelines: null, materials: null, paragraphs: [
    { paragraph_id: 5, guidelines: '' }, { paragraph_id: 2, guidelines: '지침' },
  ] }],
}

test('PUT payload includes grid settings and excludes template, layout and version fields', () => {
  const { template, pageEdits } = restoreGuideDraft(grid)
  const payload = buildGuideUpdateRequest(template, ' 수정한 제목 ', pageEdits)
  assert.deepEqual(JSON.parse(JSON.stringify(payload)), {
    guid_type: 'RESUME', title: '수정한 제목', pages: grid.pages,
  })
})

test('PUT payload preserves blank cover letter settings and paragraph order', () => {
  const { template, pageEdits } = restoreGuideDraft(cover)
  const payload = buildGuideUpdateRequest(template, cover.title, pageEdits)
  assert.deepEqual(JSON.parse(JSON.stringify(payload)), {
    guid_type: 'COVER_LETTER', title: cover.title,
    pages: [{ page_number: 1, question: '', guidelines: null, paragraphs: cover.pages[0].paragraphs }],
  })
})

test('dirty comparison ignores blank display representations and detects changed writing settings', () => {
  const { template, pageEdits } = restoreGuideDraft(cover)
  const baseline = guideDraftKey(template, cover.title, pageEdits)
  pageEdits[1].guidelines = ''
  assert.equal(guideDraftKey(template, '  자기소개서  ', pageEdits), baseline)
  pageEdits[1].paragraphs[5] = '새 지침'
  assert.notEqual(guideDraftKey(template, cover.title, pageEdits), baseline)
  pageEdits[1].paragraphs[5] = ''
  assert.equal(guideDraftKey(template, cover.title, pageEdits), baseline)
  assert.notEqual(guideDraftKey(template, '새 제목', pageEdits), baseline)
})

test('source identity, rather than list metadata, controls the dirty comparison', () => {
  const { template, pageEdits } = restoreGuideDraft(grid)
  const baseline = guideDraftKey(template, grid.title, pageEdits)
  const block = pageEdits[1].blocks[3]
  block.materialList = [{ sourceId: 27, name: '자료' }]
  block.styleSource = { sourceId: 41, name: '문체' }
  assert.equal(guideDraftKey(template, grid.title, pageEdits), baseline)
  block.materialList = []
  assert.notEqual(guideDraftKey(template, grid.title, pageEdits), baseline)
  block.materialList = [{ sourceId: 27 }]
  block.styleSource = null
  assert.notEqual(guideDraftKey(template, grid.title, pageEdits), baseline)
  block.styleSource = { sourceId: 41 }
  assert.equal(guideDraftKey(template, grid.title, pageEdits), baseline)
})

test('saves through the existing PUT endpoint and accepts an empty common response', async ({ mock }) => {
  const payload = { guid_type: 'RESUME', title: '수정', pages: [] }
  const request = mock.method(globalThis, 'fetch',
    async () => Response.json({ error: null, error_message: null, response: null }))
  await saveGuideUpdate('17', payload)
  assert.deepEqual(request.mock.calls[0].arguments, ['/api/documents/17', {
    method: 'PUT', headers: { 'Content-Type': 'application/json', 'X-Catchup-Request': '1' }, body: JSON.stringify(payload),
  }])
})

test('propagates server-provided messages and field errors from PUT', async ({ mock }) => {
  mock.method(globalThis, 'fetch', async () => Response.json({
    error: 'VALIDATION_FAILED', error_message: '입력 오류', response: null,
    field_errors: { blockList: '작성 위치를 확인해 주세요.' },
  }, { status: 400 }))
  await assert.rejects(saveGuideUpdate(17, {}), {
    message: '입력 오류', fieldErrors: { blockList: '작성 위치를 확인해 주세요.' },
  })
})

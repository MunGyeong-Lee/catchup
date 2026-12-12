import assert from 'node:assert/strict'
import { test } from 'node:test'
import { fetchGuideDraft, restoreGuideDraft } from '../src/careerRequests.js'

const gridGuide = {
  guid_id: 17,
  guid_type: 'RESUME',
  title: '저장된 이력서',
  template_structure: { pages: [
    { orientation: 'LANDSCAPE', blocks: [8, 3].map(id => ({
      id, title: null, type: 'TEXT', placement: { row: 2, column: 1, row_span: 2, column_span: 6 },
    })) },
    { orientation: 'PORTRAIT', blocks: [
      { id: 9, title: '둘째 페이지', type: 'TEXT', placement: { row: 1, column: 1, row_span: 1, column_span: 12 } },
    ] },
  ] },
  pages: [
    { page_number: 1, blocks: [
      { block_id: 8, materials: { source_ids: [42, 12], direct_input: '' },
        writing_style: { source_id: 31, direct_input: '직접 문체' }, example: '' },
      { block_id: 3, materials: null, writing_style: null, example: null },
    ] },
    { page_number: 2, blocks: [{ block_id: 9, materials: null, writing_style: null, example: '둘째 예시' }] },
  ],
}

test('restores grid settings by page and block while retaining the snapshot order', () => {
  const { template, pageEdits } = restoreGuideDraft(gridGuide)
  assert.equal(template.title, '저장된 이력서')
  assert.equal(template.documentType, 'RESUME')
  assert.deepEqual(template.pages.map(page => page.orientation), ['LANDSCAPE', 'PORTRAIT'])
  assert.deepEqual(template.pages[0].blocks.map(block => block.id), [8, 3])
  assert.deepEqual(template.pages[0].blocks[0].placement, { row: 2, column: 1, rowSpan: 2, columnSpan: 6 })
  assert.deepEqual(pageEdits[1].blocks[8], {
    materialList: [{ sourceId: 42 }, { sourceId: 12 }], directMaterial: '',
    styleSource: { sourceId: 31 }, directStyle: '직접 문체', example: '',
  })
  assert.equal(pageEdits[1].blocks[3].styleSource, null)
  assert.equal(pageEdits[2].blocks[9].example, '둘째 예시')
})

test('restores cover letter question, source IDs and paragraph guidelines including empty text', () => {
  const { template, pageEdits } = restoreGuideDraft({
    guid_type: 'COVER_LETTER', title: '저장된 자기소개서',
    template_structure: { pages: [{ heading_id: 1, paragraph_ids: [7, 2] }] },
    pages: [{ page_number: 1, question: '지원 동기', guidelines: '전체 지침',
      materials: { source_ids: [13, 2], direct_input: '직접 소재' },
      paragraphs: [{ paragraph_id: 7, guidelines: '' }, { paragraph_id: 2, guidelines: '둘째 지침' }],
    }],
  })
  assert.deepEqual(template.pages[0].paragraphs, [7, 2])
  assert.deepEqual(pageEdits[1], {
    question: '지원 동기', guidelines: '전체 지침', materialList: [{ sourceId: 13 }, { sourceId: 2 }],
    directMaterial: '직접 소재', paragraphs: { 7: '', 2: '둘째 지침' },
  })
})

test('loads the guide snapshot from its ID and passes the abort signal', async ({ mock }) => {
  const { signal } = new AbortController()
  const request = mock.method(globalThis, 'fetch', async () => Response.json({ error: null, response: gridGuide }))
  const result = await fetchGuideDraft('17', signal)
  assert.deepEqual(request.mock.calls[0].arguments, ['/api/documents/17', { signal, cache: 'no-store' }])
  assert.equal(result.template.title, gridGuide.title)
})

test('distinguishes a missing guide from a failed request', async ({ mock }) => {
  const request = mock.method(globalThis, 'fetch',
    async () => Response.json({ error: 'GUID_NOT_FOUND', response: null }, { status: 404 }))
  assert.equal(await fetchGuideDraft('18'), null)
  request.mock.mockImplementation(async () => Response.json({ error: 'INTERNAL_ERROR' }, { status: 500 }))
  await assert.rejects(fetchGuideDraft('18'), /Guide detail failed/)
})

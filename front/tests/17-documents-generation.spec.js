import assert from 'node:assert/strict'
import { test } from 'node:test'
import { guideBodyKey, requestGuideGeneration, restoreGuideDraft, saveGuideBodies } from '../src/careerRequests.js'

const updatedAt = '2026-12-15T10:20:30.123456Z'
const jobId = 'f924e450-e579-48b6-95c9-0cae4b0d48e3'
const block = { page_number: 1, block_id: 8 }
const paragraph = { page_number: 2, paragraph_id: 9 }

test('restores body text by page and original paragraph ID without trimming', () => {
  const pages = [1, 2]
  const draft = restoreGuideDraft({
    guid_type: 'COVER_LETTER', title: '가이드', updated_at: updatedAt,
    template_structure: { pages: pages.map(id => ({ heading_id: id, paragraph_ids: [9] })) },
    pages: pages.map(page_number => ({ page_number, paragraphs: [{ paragraph_id: 9 }] })),
    bodies: [{ ...paragraph, page_number: 1, content: '첫 문단' }, { ...paragraph, content: '  둘째  ' }],
  })
  assert.equal(draft.updatedAt, updatedAt)
  assert.equal(draft.bodies[guideBodyKey(paragraph)], '  둘째  ')
  assert.equal(draft.bodies[guideBodyKey({ ...paragraph, page_number: 1 })], '첫 문단')
})

test('PATCH sends one batch with the original timestamp and returns the new version', async ({ mock }) => {
  const bodies = [{ ...block, content: '' }, { ...block, page_number: 2, content: '  수정  ' }]
  const savedAt = '2026-12-15T10:21:30.654321Z'
  const request = mock.method(globalThis, 'fetch', async () =>
    Response.json({ error: null, response: { updated_at: savedAt } }))
  assert.equal(await saveGuideBodies(17, 'RESUME', updatedAt, bodies), savedAt)
  assert.deepEqual(request.mock.calls[0].arguments, ['/api/documents/17/bodies', {
    method: 'PATCH', headers: { 'Content-Type': 'application/json', 'X-Catchup-Request': '1' },
    body: JSON.stringify({ guid_type: 'RESUME', expected_updated_at: updatedAt, bodies }),
  }])
})

test('rejects a body conflict and a missing saved version', async ({ mock }) => {
  const request = mock.method(globalThis, 'fetch', async () =>
    Response.json({ error: 'GUID_BODY_CONFLICT', error_message: '동시 변경' }, { status: 409 }))
  const save = () => saveGuideBodies(17, 'RESUME', updatedAt, [{ ...block, content: '' }])
  await assert.rejects(save, /동시 변경/)
  request.mock.mockImplementation(async () => Response.json({ error: null, response: {} }))
  await assert.rejects(save, /본문/)
})

test('protected POST sends only the scope and selected position and returns the accepted UUID', async ({ mock }) => {
  const request = mock.method(globalThis, 'fetch', async () =>
    Response.json({ error: null, response: { job_id: jobId } }, { status: 202 }))
  for (const target of [null, block, paragraph]) {
    assert.equal(await requestGuideGeneration(17, target), jobId)
    assert.deepEqual(request.mock.calls.at(-1).arguments, ['/api/documents/17/generation-jobs', {
      method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Catchup-Request': '1' },
      body: JSON.stringify(target ? { scope: 'SELECTED', targets: [target] } : { scope: 'ALL' }),
    }])
  }
})

test('distinguishes plan access, origin, duplicates and invalid acceptance responses', async ({ mock }) => {
  const request = mock.method(globalThis, 'fetch')
  for (const [status, error, expected] of [
    [403, 'AI_GENERATION_PLAN_ACCESS_REQUIRED', /연결과 플랜/],
    [403, 'ACCESS_DENIED', /출처/],
    [409, 'GENERATION_JOB_DUPLICATE', /같은 대상/],
    [200, null, /접수 여부/],
    [202, null, /접수 여부/],
  ]) {
    request.mock.mockImplementation(async () => Response.json({
      error, error_message: error ? '출처 오류' : null, response: { job_id: status === 202 ? 'invalid' : jobId },
    }, { status }))
    await assert.rejects(requestGuideGeneration(17), expected)
  }
})

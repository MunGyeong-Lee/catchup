import assert from 'node:assert/strict'
import test from 'node:test'
import { requestAnalysis } from '../src/referenceAnalysisRequests.js'

const path = '/api/sources/1/analysis'
const values = { layout: '', style: '간결', sequence: '', size: '', color: '' }

test('reads the selected result separately from the pending AI suggestion', async t => {
  const analysis = { status: 'READY', job: 'a', edited: true, current: values, candidate: { ...values, style: '설명형' } }
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    assert.equal(url, path)
    assert.equal(options.cache, 'no-store')
    return Response.json({ error: null, response: analysis })
  })
  assert.deepEqual(await requestAnalysis(path), analysis)
})

test('rejects unsuccessful, incomplete and stale suggestions', async t => {
  const responses = [
    new Response(null, { status: 404 }),
    Response.json({ error: null, response: { status: 'READY', current: { style: 1 } } }),
    Response.json({ error: null, response: { status: 'LIMIT', candidate: values } }),
    Response.json({ error: null, response: { status: 'unknown' } }),
  ]
  t.mock.method(globalThis, 'fetch', async () => responses.shift())
  while (responses.length) await assert.rejects(requestAnalysis(path))
})

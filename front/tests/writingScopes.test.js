import test from 'node:test'
import assert from 'node:assert/strict'
import { proposalSettings, resolveField, templateScopes } from '../src/writingScopes.js'
import { buildGuideUpdateRequest, guideDraftKey } from '../src/careerRequests.js'

test('field precedence preserves false, empty selection and cleared instructions', () => {
  const settings = { defaults: { global: { ai: true, tone: '요약', references: [1] }, b2: { ai: false, tone: '강조' } },
    overrides: { global: { references: [] }, b2: { tone: '' } } }
  assert.deepEqual(resolveField(settings, 'b2', 'ai'), { value: false, origin: '블록' })
  assert.deepEqual(resolveField(settings, 'b2', 'tone'), { value: '', origin: '문서' })
  assert.deepEqual(resolveField(settings, 'b2', 'references').value, [])
  assert.equal(resolveField(settings, 'b2', 'length', { length: '짧게' }).origin, '개인 기본값')
  assert.equal(resolveField(settings, 'b2', 'length').origin, 'AI 판단')
})

test('paragraph settings follow editor identities when numbers are reassigned', () => {
  assert.deepEqual(templateScopes([{ id: 9, paragraphs: [5] }],
    { defaults: { p9_3: { tone: '삭제' }, p9_5: { ai: false } } }), { p9_1: { ai: false } })
})

test('document saves only overrides and refresh IDs, never client supplied analysis', () => {
  const template = { documentType: 'RESUME', pages: [], writing: { copies: { 2: {} }, refresh: [2], overrides: { global: { tone: '' } } } }
  assert.deepEqual(buildGuideUpdateRequest(template, '문서', {}), {
    guid_type: 'RESUME', title: '문서', pages: [], refresh_references: [2], writing_settings: template.writing.overrides,
  })
  assert.notEqual(guideDraftKey(template, '문서', {}), guideDraftKey({ ...template, writing: {} }, '문서', {}))
})

test('a proposal keeps explicit conditions in writing order and saves links without analysis', () => {
  const next = [{ id: 12, paragraphs: [13, 14] }]
  const changed = proposalSettings([{ blocks: [{ id: 1 }, { id: 2 }, { id: 3 }] }], next,
    { defaults: { global: { rules: '', ai: false }, b2: { tone: '수동' }, b3: { rules: '제외' } } },
    { rules: '제안', tone: '간결한 개조식', references: [5] })
  assert.deepEqual(templateScopes(next, changed), {
    global: { rules: '', ai: false, tone: '간결한 개조식', references: [5], linkOnly: true },
    p12_2: { tone: '수동' },
  })
})

test('saved personal fields stay below block defaults and explicit document clears', () => {
  const settings = { personal: { design: '남색', exclusions: '최고', references: [5], rules: '근거' },
    defaults: { b1: { design: '회색' } }, overrides: { global: { exclusions: '', references: [] } } }
  assert.deepEqual(resolveField(settings, 'b1', 'design'), { origin: '블록', value: '회색' })
  assert.deepEqual(resolveField(settings, 'b1', 'rules'), { origin: '개인 기본값', value: '근거' })
  assert.equal(resolveField(settings, 'b1', 'exclusions').value, '')
  assert.deepEqual(resolveField(settings, 'b1', 'references').value, [])
})

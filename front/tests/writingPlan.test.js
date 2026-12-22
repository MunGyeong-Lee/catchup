import assert from 'node:assert/strict'
import test from 'node:test'
import { guideDraftKey } from '../src/careerRequests.js'
import { planWarning } from '../src/writingPlan.js'

test('warns about repeated facts and claims without changing the draft', () => {
  const sections = { '1:b2': { direction: '내 역할', sourceIds: [1] }, '2:b2': { direction: '내역할', sourceIds: [2] } }
  assert.match(planWarning(sections, '2:b2'), /방향/)
  sections['2:b2'].sourceIds = [1]
  assert.match(planWarning(sections, '1:b2'), /소재/)
  assert.deepEqual(sections['2:b2'].sourceIds, [1])
  sections['2:b2'].sourceIds = []
  assert.match(planWarning(sections, '2:b2'), /부족/)
})

test('requires saving company and exclusion changes before planning', () => {
  const template = { documentType: 'COVER_LETTER', pages: [{ paragraphs: [1] }] }
  const draft = excludedIds => guideDraftKey(template, '문서', { 1: { company: { sourceId: 8 }, excludedIds } })
  assert.notEqual(draft([]), guideDraftKey(template, '문서', {}))
  assert.notEqual(draft([1]), draft([]))
})

test('allows separate actions and outcomes only in the same question', () => {
  const action = { direction: '해결 과정 설명', sourceIds: [4] }
  const result = { direction: '성과와 근거 제시', sourceIds: [4] }
  const positions = { '1:p1': { sharedExperienceIds: [4] } }
  const paired = { '1:p1': action, '1:p2': result }
  assert.equal(planWarning(paired, '1:p1', positions), '')
  assert.match(planWarning(paired, '1:p1'), /겹쳐요/)
  assert.match(planWarning({ '1:p1': action, '2:p2': result }, '1:p1', positions), /겹쳐요/)
})

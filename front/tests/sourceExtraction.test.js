import { test } from 'node:test'
import assert from 'node:assert/strict'
import { matchesSource, sourcePayload } from '../src/sourceExtraction.js'

test('normalizes names and punctuation without matching unrelated periods or types', () => {
  const career = { sourceType: 'CAREER_HISTORY', organization: 'Ｂlue·Lab', startMonth: '2020-01', endMonth: '2021-02' }
  const edited = { ...career, organization: 'blue LAB', startMonth: '2020.01' }
  assert.ok(matchesSource(career, edited))
  for (const change of [{ startMonth: '2020-02' }, { endMonth: '2021-03' }, { organization: 'red' },
    { sourceType: 'EXPERIENCE' }]) assert.ok(!matchesSource(career, { ...edited, ...change }))
})

test('matches the experience title or certificate name and checks available dates and institutions', () => {
  const project = { sourceType: 'EXPERIENCE', title: '검색 API', organization: 'A', startMonth: '2024-01' }
  assert.ok(matchesSource(project, { ...project, title: '검색-api' }))
  assert.ok(!matchesSource(project, { ...project, organization: 'B' }))
  assert.ok(!matchesSource(project, { ...project, title: '배치' }))
  const certificate = { sourceType: 'CERTIFICATION', name: 'SQL-D', issuer: 'A', issuedOn: '2025-02-01' }
  assert.ok(matchesSource(certificate, { ...certificate, name: 'sqld' }))
  assert.ok(!matchesSource(certificate, { ...certificate, issuedOn: '2024-02-01' }))
  assert.ok(!matchesSource(certificate, { ...certificate, issuer: 'B' }))
  assert.ok(!matchesSource({ sourceType: 'REFERENCE' }, { sourceType: 'REFERENCE' }))
})

test('manual and reviewed sources separate certificate and display names', () => {
  assert.deepEqual(sourcePayload('CERTIFICATION', '자격', { name: 'SQLD', issuedOn: '2024-01-01' }), {
    source_type: 'CERTIFICATION', name: '자격', certificate_name: 'SQLD', issued_on: '2024-01-01',
  })
})

import assert from 'node:assert/strict'
import { test } from 'node:test'
import { companyGeneration, companyPositions } from '../src/companyChange.js'

test('회사별 위치를 페이지와 문항·블록으로 구별하고 같은 블록의 영역을 묶는다', () => {
  const body = ['first', 'second'].map(areaId => ({ target: { page_number: 1, block_id: 9 }, areaId }))
  body.push({ target: { page_number: 2, paragraph_id: 9 } })
  const positions = companyPositions({ body }, {
    1: { blocks: { 9: { company: { sourceId: 12 } } } }, 2: { company: { sourceId: 14 } },
  }, 'BODY')
  assert.deepEqual(positions.map(item => item.position), ['1:b9', '1:b9', '2:p9'])
  const request = companyGeneration('BODY', positions.filter(item => item.companyId === 12), { skills: ['검색'] }, 'now')
  assert.equal(request.scope, 'SELECTED')
  assert.equal(request.expected_updated_at, 'now')
  assert.deepEqual(request.targets, [{ page_number: 1, block_id: 9, area_ids: ['first', 'second'] }])
})

test('전체·빈 선택 재생성을 거부한다', () => {
  assert.throws(() => companyGeneration('ALL', [{}], {}))
  assert.throws(() => companyGeneration('BLOCKS', [], {}))
})

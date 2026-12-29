import assert from 'node:assert/strict'
import { test } from 'node:test'
import { dragBounds } from './dragBounds.js'

const block = { x: 10, y: 20, width: 50, height: 30 }
const layout = { innerWidth: 170, innerHeight: 257 }

test('모서리를 여백 밖으로 끌어도 반대쪽 끝은 고정된다', () => {
  assert.deepEqual(dragBounds(block, layout, 'ne', 500, -500), { x: 10, y: 0, width: 160, height: 50 })
  assert.deepEqual(dragBounds(block, layout, 'sw', -500, 500), { x: 0, y: 20, width: 60, height: 237 })
})

test('반대편을 지나도 뒤집히지 않고 최소 0.1mm를 유지한다', () => {
  assert.deepEqual(dragBounds(block, layout, 'nw', 100, 100), { x: 59.9, y: 49.9, width: 0.1, height: 0.1 })
  assert.deepEqual(dragBounds(block, layout, 'se', -100, -100), { x: 10, y: 20, width: 0.1, height: 0.1 })
})

test('이동은 크기를 유지하며 여백 안에서 멈춘다', () => {
  assert.deepEqual(dragBounds(block, layout, undefined, -300, 300), { x: 0, y: 227 })
})

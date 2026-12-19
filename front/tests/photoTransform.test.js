import assert from 'node:assert/strict'
import { test } from 'node:test'
import { photoGeometry, photoSource } from '../src/photoTransform.js'

test('source selection respects replacement and explicit removal without touching the guide', () => {
  assert.equal(photoSource({}, '/guide'), '/guide')
  assert.equal(photoSource({ src: 'replacement' }, '/guide'), 'replacement')
  assert.equal(photoSource({ removed: true }, '/guide'), null)
})

test('portrait and landscape photos align on every edge and center by default', () => {
  for (let alignment = 0; alignment < 9; alignment++) {
    const horizontal = photoGeometry({ alignment }, 200, 100, 100, 100)
    const vertical = photoGeometry({ alignment }, 100, 200, 100, 100)
    assert.equal(horizontal.centerY, 25 + 25 * Math.floor(alignment / 3))
    assert.equal(vertical.centerX, 25 + 25 * (alignment % 3))
  }
  const centered = photoGeometry({}, 100, 200, 100, 100)
  assert.deepEqual([centered.centerX, centered.centerY, centered.width, centered.height], [50, 50, 50, 100])
})

test('cover drag stops at the image edge and survives resizing the viewport', () => {
  const filled = photoGeometry({ fit: 'COVER' }, 200, 100, 100, 100)
  const move = filled.move(-150, 100)
  assert.deepEqual(move, { offsetX: -0.5, offsetY: 0 })
  const large = photoGeometry({ fit: 'COVER', ...move }, 200, 100, 800, 800)
  assert.equal(large.centerX, 0)
  assert.equal(large.move(400, 0).offsetX, 0)
})

test('quarter turns, circle, zoom and stretch use the visible crop frame', () => {
  const cropped = photoGeometry({ rotation: 90, circle: true, zoom: 2 }, 200, 100, 80, 100)
  assert.deepEqual([cropped.width, cropped.height, cropped.centerX, cropped.centerY], [160, 80, 40, 50])
  const stretched = photoGeometry({ fit: 'STRETCH', rotation: 270, radius: 25 }, 100, 200, 80, 200)
  assert.deepEqual([stretched.width, stretched.height, stretched.radius], [200, 80, 20])
})

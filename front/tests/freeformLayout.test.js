import test from 'node:test'
import assert from 'node:assert/strict'
import { clamp, getPageLayout, mm } from '../src/freeformLayout.js'

test('millimetre bounds respect orientation, margins and rounding', () => {
  const page = getPageLayout({ orientation: 'LANDSCAPE', design: { margins: { left: 20, bottom: 12 } } })
  assert.equal(page.innerWidth, 262)
  assert.equal(page.innerHeight, 183)
  assert.equal(mm(1.23456), 1.235)
  assert.equal(clamp(300, 0, page.innerWidth), 262)
  assert.equal(getPageLayout({ orientation: 'PORTRAIT', design: {} }).innerWidth, 180)
})

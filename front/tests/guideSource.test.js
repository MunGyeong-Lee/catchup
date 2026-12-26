import assert from 'node:assert/strict'
import test from 'node:test'
import { canApplyGuide, guideSaved, personalInstructions } from '../src/guideSource.js'

test('personal settings contribute instructions without embedding reference originals', () => {
  assert.equal(personalInstructions({ tone: ' 명료하게 ', rules: '사실만', references: [9] }),
    '문체 · 명료하게\n작성 방향 · 사실만')
})

test('declining document review only sends the saved source and selected IDs', t => {
  globalThis.window = new EventTarget()
  t.after(() => { delete globalThis.window })
  const events = []
  for (const name of ['catchup:guide-saved', 'catchup:guide-review']) {
    window.addEventListener(name, event => events.push([name, event.detail]))
  }
  guideSaved(8, [1, 2], 3, false)
  assert.deepEqual(events, [['catchup:guide-saved', { sourceId: 8, referenceIds: [1, 2], companyId: 3 }]])
  guideSaved(9, [], null, true)
  assert.deepEqual(events[2], ['catchup:guide-review', { sourceId: 9, referenceIds: [], companyId: null }])
})

test('approval is document-specific and a chat conflict requires separate confirmation', () => {
  assert.equal(canApplyGuide(2, [1], false, true), false)
  assert.equal(canApplyGuide(1, [1], true), false)
  assert.equal(canApplyGuide(1, [1], true, false), false)
  assert.equal(canApplyGuide(1, [1], true, true), true)
  assert.equal(canApplyGuide(1, [1], false), true)
})

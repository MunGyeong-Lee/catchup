import test from 'node:test'
import assert from 'node:assert/strict'
import {
  alignBlocks, convertGridPage, copyBlocks, dragBounds, getPageLayout, hasContent,
  pasteBlocks, reorderLayers, resizePage, selectedBounds, transformBlocks, updateBlocks,
} from '../src/freeformLayout.js'
import { buildTemplateRequest, restoreTemplateDraft } from '../src/templateDraft.js'

const grid = {
  id: 1, orientation: 'LANDSCAPE',
  blocks: [1, 2, 3].map((id, index) => ({ id, type: 'TEXT', title: '블록 ' + id,
    placement: { row: 17, column: 1 + 3 * index, columnSpan: 3, rowSpan: 4 } })),
}

test('legacy projection keeps empty rows and spans, and page resizing keeps blocks inside margins', () => {
  const page = convertGridPage(grid)
  const bounds = selectedBounds(page, [1, 2, 3])
  assert.deepEqual(bounds, { x: 0, y: 136, width: 192.75, height: 34 })
  assert.equal(page.design.blocks[1].style.padding.left, 2)
  const narrowed = resizePage(page, 'PORTRAIT', { top: 5, bottom: 20, left: 20, right: 15 })
  assert.equal(getPageLayout(narrowed).innerWidth, 175)
  assert.equal(narrowed.design.blocks[3].x + narrowed.design.blocks[3].width, 175)
  assert.deepEqual(grid.blocks[0].placement, page.blocks[0].placement)
})

test('group resizing preserves relative positions and components with scoped authoring areas', () => {
  const card = { id: 'card', type: 'METRIC_CARD', items: [{ label: '매출', value: '10%', areaId: 'sales' }] }
  const page = updateBlocks(convertGridPage(grid), [1, 2], { groupId: 'pair', content: [card] })
  const resized = transformBlocks(page, [1, 2], { x: 10, y: 20, width: 90, height: 50 })
  const ids = [4, 5]
  const copied = pasteBlocks(resized, copyBlocks(resized, [1, 2]), () => ids.shift()).page
  assert.equal(copied.design.blocks[2].x, 55)
  assert.equal(copied.design.blocks[2].width, 45)
  assert.equal(copied.design.blocks[4].groupId, copied.design.blocks[5].groupId)
  assert.notEqual(copied.design.blocks[4].groupId, 'pair')
  assert.deepEqual(copied.design.blocks[4].content, [card])
  copied.design.blocks[4].content[0].items[0].value = '15%'
  assert.equal(copied.design.blocks[1].content[0].items[0].value, '10%')
  const { payload, fieldErrors } = buildTemplateRequest('PORTFOLIO', '발표', [copied])
  assert.deepEqual(fieldErrors, {})
  const restored = restoreTemplateDraft(JSON.parse(JSON.stringify(payload))).pages[0]
  assert.equal(restored.design.blocks[4].content[0].items[0].areaId, 'sales')
  assert.equal(restored.design.blocks[4].content[0].items[0].value, '15%')
  assert.equal(restored.design.blocks[1].content[0].items[0].value, '10%')
})

test('eight handles keep opposite edges anchored and layer order is independent of block ids', () => {
  const page = convertGridPage(grid)
  for (const side of ['nw', 'n', 'ne', 'e', 'se', 's', 'sw', 'w']) {
    const { x, y, width, height } = dragBounds({ x: 10, y: 10, width: 20, height: 20 }, side, 4, 3, getPageLayout(page))
    assert.equal(x, side.includes('w') ? 14 : 10)
    assert.equal(y, side.includes('n') ? 13 : 10)
    assert.equal(x + width, side.includes('e') ? 34 : 30)
    assert.equal(y + height, side.includes('s') ? 33 : 30)
  }
  const layered = reorderLayers(page, [1], 'front')
  assert.equal(layered.design.blocks[1].zIndex, 2)
  assert.equal(reorderLayers(layered, [1], 'lower').design.blocks[1].zIndex, 1)
  const aligned = alignBlocks(page, [1, 2, 3], 'x', 'start')
  assert.equal(aligned.design.blocks[2].x, 0)
  const spread = alignBlocks(updateBlocks(page, [2], { x: 12 }), [1, 2, 3], 'x', 'distribute')
  assert.equal(spread.design.blocks[2].x, page.design.blocks[2].x)
})

test('Backspace ignores labels and styling but protects text, images and cards', () => {
  assert.ok(!hasContent({ style: { background: { color: '#abcdef' } }, title: '이름' }))
  assert.ok(!hasContent({ content: [{ type: 'TEXT', text: '   ' }] }))
  for (const item of [{ type: 'TEXT', text: '보존' }, { type: 'IMAGE' }, { type: 'METRIC_CARD' }]) {
    assert.ok(hasContent({ content: [item] }))
  }
})

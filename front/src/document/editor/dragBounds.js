import { clamp, mm } from '../../freeformLayout.js'

function resizeAxis(start, size, delta, limit, fromStart) {
  const end = start + size
  const nextSize = fromStart
    ? clamp(size - delta, 0.1, end)
    : clamp(size + delta, 0.1, limit - start)
  return [fromStart ? mm(end - mm(nextSize)) : start, mm(nextSize)]
}

export function dragBounds(block, layout, corner, dx, dy) {
  if (!corner) return {
    x: mm(clamp(block.x + dx, 0, layout.innerWidth - block.width)),
    y: mm(clamp(block.y + dy, 0, layout.innerHeight - block.height)),
  }
  const [x, width] = resizeAxis(block.x, block.width, dx, layout.innerWidth, corner.endsWith('w'))
  const [y, height] = resizeAxis(block.y, block.height, dy, layout.innerHeight, corner.startsWith('n'))
  return { x, y, width, height }
}

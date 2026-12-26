const sides = ['top', 'right', 'bottom', 'left']
export const allSides = value => Object.fromEntries(sides.map(side => [side, value]))
export const mm = value => Math.round(value * 1000) / 1000
export const clamp = (value, min, max) => Math.min(max, Math.max(min, value))

/** All coordinates in the editor are millimetres from the inside of the page margins. */
export function getPageLayout(page) {
  const [width, height] = page.orientation === 'LANDSCAPE' ? [297, 210] : [210, 297]
  const margins = page.design ? { ...allSides(15), ...page.design.margins } : allSides(20)
  return { width, height, margins,
    innerWidth: mm(width - margins.left - margins.right),
    innerHeight: mm(height - margins.top - margins.bottom) }
}

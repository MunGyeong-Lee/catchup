import { plainText } from './richText.js'

export function writingAreas(block) {
  return block.areas?.length ? block.areas : [{ id: 'body', name: '본문', ratio: 1 }]
}

// The order of placeholders and generated elements in the document is also the generation order.
// Keep the instructions when a marker moves or becomes multiple generated elements.
export function reconcileAreas(block, content) {
  if (!block.areas?.length && !content.some(item => item.type === 'AREA')) return { content }
  const original = new Map((block.areas ?? []).map(area => [area.id, area]))
  const areas = new Map()
  const implicit = original.size === 1 && original.has('body') && !block.content?.some(item => item.areaId)
  if (implicit && content.some(item => item.type === 'AREA')) {
    const first = content.find(item => item.type === 'AREA')
    const body = original.get('body')
    const name = body.name === '본문' ? first.name : body.name
    original.clear()
    original.set(first.areaId, { ...body, id: first.areaId, name })
    content = content.map(item => item === first ? { ...item, name } : item)
  }
  for (const item of content) {
    if (!item.areaId || areas.has(item.areaId)) continue
    const previous = original.get(item.areaId)
    if (previous) areas.set(item.areaId, previous)
    else if (item.type === 'AREA') areas.set(item.areaId, { id: item.areaId, name: item.name, ratio: 1 })
  }
  for (const area of original.values()) {
    if (!areas.has(area.id) && !block.content?.some(item => item.type === 'AREA' && item.areaId === area.id)) {
      areas.set(area.id, area)
    }
  }
  return { content, areas: [...areas.values()] }
}

export function updateArea(block, id, values) {
  const areas = writingAreas(block).map(area => area.id === id ? { ...area, ...values } : area)
  if (values.name == null) return { areas }
  const content = (block.content ?? []).map(item => item.type === 'AREA' && item.areaId === id
    ? { ...item, name: values.name } : item)
  return { areas, content }
}

export function currentCharacterCount(block) {
  const content = block.content ?? []
  const explicit = block.areas?.some(area => area.id !== 'body')
  return [...plainText(explicit ? content.filter(item => item.areaId) : content)].length
}

export function capacityRequest(block, commonStyle) {
  // Background image data and the author's notes do not affect text layout.
  const { x, y, width, height, zIndex, mode, content, style, areas } = block
  const layout = { x, y, width, height, zIndex, mode, content,
    style: { padding: style?.padding, borders: style?.borders, body: style?.body },
    areas: areas?.map(({ id, name, ratio, style }) => ({ id, name, ratio, style })),
  }
  return JSON.stringify({ block: layout, commonStyle: commonStyle ?? {} })
}

export function capacityStatus(current, result) {
  if (result?.overflowLines > 0) return 'overflow'
  if (current > result?.recommended) return 'warning'
  return 'normal'
}

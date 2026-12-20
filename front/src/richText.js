export function plainText(content = []) {
  return content.filter(item => item.type !== 'DIVIDER' && item.type !== 'AREA').map(item => item.type === 'TEXT' ? item.text ?? ''
    : [item.title, ...(item.items ?? []).map(field => [field.label, field.value].filter(Boolean).join(' '))]
      .filter(Boolean).join('\n')).join('\n')
}

export function safeLink(value) {
  try {
    const url = new URL(value)
    return ['http:', 'https:'].includes(url.protocol) ? url.href : null
  } catch {
    return null
  }
}

// Scale every point value against the same A4 container as the block coordinates.
export const pointSize = value => `calc(${Number(value) * 100 * 25.4 / 72}cqw / var(--paper-width))`
export const color = value => /^#[a-f0-9]{6}$/i.test(value) ? value : 'inherit'
export const decorations = {
  bold: value => value ? 'font-weight:700' : 'font-weight:400', italic: () => 'font-style:italic',
  strike: () => 'text-decoration:line-through', underline: () => 'text-decoration:underline',
  fontSize: value => 'font-size:' + pointSize(value), color: value => 'color:' + color(value),
  highlight: value => 'background-color:' + color(value), letterSpacing: value => 'letter-spacing:' + pointSize(value),
  href: () => 'text-decoration:underline;color:var(--color-brand)',
}

export function textStyle(values) {
  return Object.entries(values).filter(([key, value]) => Object.hasOwn(decorations, key) && (key === 'bold' || value !== false))
    .map(([key, value]) => decorations[key](value)).join(';')
}

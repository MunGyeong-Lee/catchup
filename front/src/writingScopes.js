export function writingPositions(pages) {
  return [['global', '전체'], ...pages.flatMap((page, index) => page.paragraphs
    ? page.paragraphs.map((id, offset) => [`p${page.id}_${id}`, `${index + 1}번 문항 · 문단 ${offset + 1}`, `p${page.id}_${offset + 1}`])
    : page.blocks.map(block => [`b${block.id}`, `${index + 1}쪽 · ${block.title || '블록 ' + block.id}`]))]
}

export function templateScopes(pages, settings) {
  return Object.fromEntries(writingPositions(pages).filter(([key]) => settings?.defaults?.[key])
    .map(([key, , storedKey]) => [storedKey ?? key, settings.defaults[key]]))
}

export function resolveField(settings, key, field, personal = settings?.personal ?? {}) {
  for (const [scope, origin] of [
    [settings?.overrides?.[key], '문서'], [settings?.overrides?.global, '문서 전체'],
    [settings?.defaults?.[key], key === 'global' ? '템플릿 전체' : '블록'],
    [settings?.defaults?.global, '템플릿 전체'], [personal, '개인 기본값'],
  ]) {
    if (scope?.[field] != null) return { value: scope[field], origin }
  }
  return { origin: 'AI 판단' }
}

export function writingMode(settings, blockId, design) {
  const { value } = resolveField(settings, 'b' + blockId, 'ai')
  return value == null ? design?.mode : value ? 'AI' : 'MANUAL'
}

export function hasAnalyzedReferences(template) {
  return template.pages.some(page => page.blocks?.some(block => {
    const ids = resolveField(template.writing, 'b' + block.id, 'references').value
    return ids?.some(id => template.writing.copies?.[id]?.analysis)
  }))
}

// 배치를 교체해도 새 위치가 존재하는 범위에서 직접 입력한 조건을 작성 순서대로 유지한다.
export function proposalSettings(previousPages, nextPages, settings, global) {
  const defaults = { global: { ...global, ...settings?.defaults?.global, linkOnly: true } }
  const nextPositions = writingPositions(nextPages)
  writingPositions(previousPages).forEach(([key], index) => {
    if (index && nextPositions[index] && settings?.defaults?.[key]) {
      defaults[nextPositions[index][0]] = settings.defaults[key]
    }
  })
  return { defaults }
}

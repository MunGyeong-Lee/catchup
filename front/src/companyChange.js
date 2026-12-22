import { regenerationRequest } from './regeneration.js'

export function companyPositions(options, edits, mode) {
  return (mode === 'BLOCKS' ? options.blocks : options.body).map(choice => {
    const { page_number: page, block_id: block, paragraph_id: paragraph } = choice.target
    const settings = block == null ? edits[page] : edits[page]?.blocks?.[block]
    return { ...choice, companyId: settings?.company?.sourceId ?? null,
      position: page + ':' + (block == null ? 'p' + paragraph : 'b' + block),
      previous: settings?.recommendedIds ?? [] }
  })
}

export function companyGeneration(mode, positions, conditions, updatedAt) {
  if (!positions.length || !['BODY', 'BLOCKS'].includes(mode)) throw new Error('변경할 위치를 선택해 주세요.')
  const posting = Object.values(conditions).flat().join(', ')
  return { ...regenerationRequest(mode, positions,
    ('지원 공고 조건은 사실 근거가 아닙니다. 선택한 소재에서 확인된 경험만 작성하세요. 공고 조건 ' + posting).slice(0, 2000)),
    expected_updated_at: updatedAt }
}

import { apiFetch } from './apiFetch.js'

export async function requestWritingPlan(documentId, method, plan, signal) {
  const response = await apiFetch(`/api/documents/${encodeURIComponent(documentId)}/writing-plan`, {
    method, signal, cache: 'no-store',
    ...(plan && {
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ expectedUpdatedAt: plan.updatedAt, flow: plan.flow, sections: plan.sections }),
    }),
  })
  const body = await response.json()
  if (!response.ok || body.error) {
    if (response.status === 429) throw new Error('ChatGPT 사용 한도에 도달했어요. 직접 편집하거나 나중에 다시 시도해 주세요.')
    if (body.error === 'AI_CONNECTION_NOT_REGISTERED') throw new Error('ChatGPT 연결이 없어요. 직접 편집할 수 있어요.')
    if (response.status === 409) throw new Error('문서가 변경됐어요. 문서를 다시 열고 계획을 확인해 주세요.')
    throw new Error(body.error_message || '작성 계획을 처리하지 못했어요.')
  }
  return body.response
}

function pairedFacts(first, second) {
  return ['담당 역할 구체화', '해결 과정 설명'].includes(first) && second === '성과와 근거 제시'
}

export function planWarning(sections, key, positions = {}) {
  const current = sections[key]
  const others = Object.entries(sections).filter(([position]) => position !== key).map(([, section]) => section)
  if (!current.sourceIds.length) return '근거가 부족해요. 가이드에서 사실 소재를 선택해 주세요.'
  for (const [position, section] of Object.entries(sections)) {
    if (position === key) continue
    const shared = section.sourceIds.filter(id => current.sourceIds.includes(id))
    if (!shared.length) continue
    const sameQuestion = key.includes(':p') && position.startsWith(key.split(':')[0] + ':p')
    const complementary = pairedFacts(section.direction, current.direction) || pairedFacts(current.direction, section.direction)
    if (!sameQuestion || !complementary || !shared.every(id => positions[key]?.sharedExperienceIds?.includes(id))) {
      return '다른 위치와 소재가 겹쳐요.'
    }
  }
  const claim = current.direction.trim().replaceAll(/\s+/g, '')
  if (claim && others.some(section => section.direction.replaceAll(/\s+/g, '') === claim)) return '다른 위치와 작성 방향이 같아요.'
  return ''
}

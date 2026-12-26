import { apiFetch } from '../../apiFetch.js'

export const templateTypes = {
  RESUME: '이력서',
  CAREER_DESCRIPTION: '경력기술서',
  PORTFOLIO: '포트폴리오',
}

export function newTemplate(documentType) {
  if (!Object.hasOwn(templateTypes, documentType)) throw new Error('지원하지 않는 템플릿 유형입니다.')
  return { title: '', documentType, structure: {
    schemaVersion: 1, pages: [{ pageId: crypto.randomUUID(), blocks: [] }],
  } }
}

async function request(path, method = 'GET', body) {
  const response = await apiFetch('/api/templates' + path, {
    method, cache: 'no-store',
    ...(body && { headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) }),
  })
  const payload = await response.json()
  if (!response.ok || payload.error) {
    throw new Error(response.status === 409 ? '다른 곳에서 변경됐습니다. 목록에서 다시 열어 주세요.'
      : payload.error_message || '템플릿 요청에 실패했습니다.')
  }
  return payload.response
}

export function getTemplates(documentType, pageNumber) {
  return request('?' + new URLSearchParams({ documentType, page_number: pageNumber, page_size: 20 }))
}

export function getTemplate(templateId) {
  return request('/' + templateId)
}

export function saveTemplate({ templateId, title, documentType, structure, revision }) {
  return request(templateId ? '/' + templateId : '', templateId ? 'PUT' : 'POST',
    { title: title.trim(), documentType, structure, revision })
}

export function deleteTemplate({ templateId, revision }) {
  return request('/' + templateId + '?revision=' + revision, 'DELETE')
}

export async function copyTemplate({ templateId, documentType }) {
  if (!Object.hasOwn(templateTypes, documentType)) throw new Error('지원하지 않는 템플릿 유형입니다.')
  const content = await request('/' + templateId + '/copy?documentType=' + documentType)
  return { templateId, documentType, content }
}

import { apiFetch } from './apiFetch.js'

export function sourcePayload(sourceType, name, details) {
  const fields = Object.entries(details).map(([key, value]) => [
    key === 'name' ? 'certificate_name' : key.replace(/[A-Z]/g, letter => '_' + letter.toLowerCase()),
    value,
  ])
  return { source_type: sourceType, name, ...Object.fromEntries(fields) }
}

function normalize(value = '') {
  return value.normalize('NFKC').toLowerCase().replace(/[^\p{L}\p{N}]/gu, '')
}

export function matchesSource(left, right) {
  if (left.sourceType !== right.sourceType) return false
  const same = key => Boolean(normalize(left[key])) && normalize(left[key]) === normalize(right[key])
  const compatible = key => !normalize(left[key]) || !normalize(right[key]) || same(key)
  switch (left.sourceType) {
    case 'CAREER_HISTORY':
      return same('organization') && same('startMonth') && compatible('endMonth') && compatible('role')
    case 'EXPERIENCE':
      return same('title') && compatible('organization') && compatible('startMonth') && compatible('endMonth')
    case 'CERTIFICATION':
      return same('name') && compatible('issuer') && compatible('issuedOn')
    case 'OTHER_TEXT':
      return same('sourceName')
    default:
      return false
  }
}

async function post(path, body, signal, fields = []) {
  const response = await apiFetch(path, {
    method: 'POST', body, signal,
    headers: typeof body === 'string' ? { 'Content-Type': 'application/json' } : undefined,
  })
  const payload = await response.json().catch(() => null)
  if (!payload) throw new Error('응답을 확인할 수 없어요. 저장 여부를 목록에서 확인해 주세요.')
  if (!response.ok || payload.error) {
    const explanation = Object.entries(payload.field_errors ?? {}).map(([key, message]) => {
      const fieldName = key === 'certificateName' ? 'name' : key
      const label = key === 'name' ? '소스 이름' : fields.find(field => field.name === fieldName)?.label
      return label ? label + ' · ' + message : message
    }).join(' ')
    if (path.endsWith('/extract') && payload.error === 'AI_GENERATION_INVALID_RESPONSE') {
      throw new Error('ChatGPT가 유효한 사실 후보를 반환하지 않았어요.')
    }
    throw new Error(explanation || payload.error_message || '요청을 처리하지 못했어요.')
  }
  return payload.response
}

export async function extractSources(file, signal) {
  const body = new FormData()
  body.append('file', file)
  return post('/api/sources/extract', body, signal)
}

export async function registerCandidate(row, fields, file, signal) {
  const details = {}
  for (const { name } of fields) {
    if (row[name] !== undefined && row[name] !== '') details[name] = row[name]
  }
  const json = JSON.stringify(sourcePayload(row.sourceType, row.sourceName, details))
  let body = json
  if (row.sourceType === 'REFERENCE') {
    body = new FormData()
    body.append('source', new Blob([json], { type: 'application/json' }))
    body.append('requestId', row.id)
    body.append('files', file)
  }
  const result = await post('/api/sources', body, signal, fields)
  if (!result?.sourceId) throw new Error('저장 여부를 목록에서 확인해 주세요.')
  return result.sourceId
}

import { apiFetch } from './apiFetch.js'

export async function fetchSourcePage(pageNumber, sourceType, signal) {
  const query = new URLSearchParams({ page_number: pageNumber, page_size: 9 })
  if (sourceType) query.set('sourceType', sourceType)
  const response = await apiFetch(`/api/sources?${query}`, {
    signal, cache: 'no-store',
  })
  if (!response.ok) throw new Error('Source list failed')
  const payload = await response.json()
  if (payload.error !== null || !Array.isArray(payload.response?.items)) throw new Error('Invalid list response')
  return payload.response
}

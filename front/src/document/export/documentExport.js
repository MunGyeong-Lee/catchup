import { apiFetch } from '../../apiFetch.js'

export function exportFormats(documentType) {
  if (documentType === 'COVER_LETTER') return ['PDF']
  return ['RESUME', 'CAREER_DESCRIPTION', 'PORTFOLIO'].includes(documentType) ? ['PDF', 'PNG'] : []
}

/** Download the saved revision. The caller must save pending edits first. */
export async function downloadDocument({ documentId, documentType, revision }, format, signal) {
  if (!exportFormats(documentType).includes(format) || !/^[1-9]\d*$/.test(String(documentId))
    || !/^\d+$/.test(String(revision))) throw new Error('문서와 출력 형식을 확인해 주세요.')
  const query = new URLSearchParams({ revision, format })
  const response = await apiFetch(`/api/documents/${documentId}/exports?${query}`, { signal, cache: 'no-store' })
  if (!response.ok) {
    const body = await response.json().catch(() => null)
    throw Object.assign(new Error(body?.error_message || '문서를 내려받지 못했어요.'), {
      status: response.status, code: body?.error,
    })
  }
  const type = response.headers.get('Content-Type')?.split(';')[0]
  const extension = format === 'PDF' ? (type === 'application/pdf' && 'pdf')
    : (type === 'image/png' && 'png') || (type === 'application/zip' && 'zip')
  if (!extension) throw new Error('파일 형식을 확인할 수 없어요.')
  const encoded = /filename\*=UTF-8''([^;]+)/i.exec(response.headers.get('Content-Disposition'))?.[1]
  const name = decodeURIComponent(encoded || '').replace(/[\p{Cc}\p{Cf}\\/<>:"|?*]/gu, '_')
  const link = document.createElement('a')
  link.download = name.endsWith('.' + extension) ? name : 'document.' + extension
  const blob = await response.blob()
  signal?.throwIfAborted()
  link.href = URL.createObjectURL(blob)
  try {
    link.click()
  } finally {
    setTimeout(() => URL.revokeObjectURL(link.href), 1000)
  }
}

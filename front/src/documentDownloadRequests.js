import { apiFetch } from './apiFetch.js'
export const documentDownloadFormats = ['PDF', 'DOCX', 'JPG']
export const documentDownloadFailureMessage = '문서를 내려받지 못했어요. 다시 시도해 주세요.'

const fileExtensions = new Map([
  ['application/pdf', 'pdf'],
  ['application/vnd.openxmlformats-officedocument.wordprocessingml.document', 'docx'],
  ['image/jpeg', 'jpg'],
  ['application/zip', 'zip'],
])

function decodeUtf8Filename(value) {
  const encodedFilename = /^UTF-8'[^']*'(.+)$/i.exec(value)
  if (!encodedFilename) return ''

  try {
    return decodeURIComponent(encodedFilename[1])
  } catch {
    return ''
  }
}

function sanitizeFilename(value = '') {
  // Strip path components and characters that can hide or alter the extension.
  return value.split(/[/\\]/).at(-1)
    .replace(/[\p{Cc}\p{Cf}<>:"|?*]/gu, '_')
    .replace(/^[. ]+|[. ]+$/g, '')
}

function getDownloadFilename(disposition, extension) {
  const parameters = new Map()
  const parameterPattern = /;\s*([\w*-]+)\s*=\s*(?:"((?:\\.|[^"\\])*)"|([^;]*))/g
  for (const [, name, quotedValue, unquotedValue] of (disposition ?? '').matchAll(parameterPattern)) {
    parameters.set(name.toLowerCase(), quotedValue?.replace(/\\(["\\])/g, '$1') ?? unquotedValue.trim())
  }

  const filename = sanitizeFilename(decodeUtf8Filename(parameters.get('filename*')))
    || sanitizeFilename(parameters.get('filename'))
  const suffix = /\.([^.]+)$/.exec(filename)
  const currentExtension = suffix?.[1].toLowerCase()
  const matchingExtension = currentExtension === extension || (extension === 'jpg' && currentExtension === 'jpeg')
  let stem = sanitizeFilename(suffix ? filename.slice(0, suffix.index) : filename)
  if (!stem || /^=\?.+\?=$/.test(filename)) stem = 'document'
  if (/^(?:con|prn|aux|nul|com[1-9¹²³]|lpt[1-9¹²³])(?:\.|$)/i.test(stem)) stem = '_' + stem
  return stem + (matchingExtension ? suffix[0] : '.' + extension)
}

// Keep GET available to callers requesting the saved document without export options.
export async function fetchDocumentDownload(documentId, format, signal, beforeDownload, options) {
  if (beforeDownload && !await beforeDownload()) return null
  if (signal?.aborted) return null
  const base = '/api/documents/' + encodeURIComponent(documentId)
  const endpoint = options ? base + '/export' : base + '/download?format=' + encodeURIComponent(format)
  const request = { signal, cache: 'no-store' }
  if (options) {
    request.method = 'POST'
    request.headers = { 'Content-Type': 'application/json' }
    request.body = JSON.stringify({ format, ...options })
  }
  let response
  try {
    response = await apiFetch(endpoint, request)
  } catch (cause) {
    throw new Error(documentDownloadFailureMessage, { cause })
  }
  const overflow = readOverflow(response)
  if (!response.ok) {
    const body = await response.json().catch(() => null)
    const message = body?.error_message
    throw Object.assign(new Error(
      typeof message === 'string' && message.trim() ? message : documentDownloadFailureMessage,
    ), { code: body?.error, overflow })
  }

  const contentType = response.headers.get('Content-Type')?.split(';')[0].trim().toLowerCase()
  const extension = fileExtensions.get(contentType)
  if (!extension || (options?.preview && extension !== 'pdf')) throw new Error(documentDownloadFailureMessage)

  const filename = getDownloadFilename(response.headers.get('Content-Disposition'), extension)
  try {
    return { blob: await response.blob(), filename, overflow }
  } catch (cause) {
    throw new Error(documentDownloadFailureMessage, { cause })
  }
}

function readOverflow(response) {
  const header = response.headers.get('X-Document-Overflow')
  if (!header) return []
  try {
    const items = JSON.parse(header)
    if (Array.isArray(items)) {
      return items.filter(item => Number.isInteger(item?.page) && Number.isInteger(item.block)
        && Number.isFinite(item.excess))
    }
  } catch {
    // Keep the server error message even if the optional detail header is malformed.
  }
  return []
}

export function saveDocumentDownload({ blob, filename }) {
  const link = document.createElement('a')
  const url = URL.createObjectURL(blob)
  try {
    link.href = url
    link.download = filename
    link.hidden = true
    document.body.append(link)
    link.click()
  } finally {
    link.remove()
    // Let the browser begin consuming the object URL before revoking it.
    setTimeout(() => URL.revokeObjectURL(url), 1000)
  }
}

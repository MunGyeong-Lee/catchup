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

export async function fetchDocumentDownload(documentId, format, signal, beforeDownload) {
  if (beforeDownload && !await beforeDownload()) return null
  if (signal?.aborted) return null
  const endpoint = '/api/documents/' + encodeURIComponent(documentId) + '/download?format=' + encodeURIComponent(format)
  let response
  try {
    response = await fetch(endpoint, { signal, cache: 'no-store' })
  } catch (cause) {
    throw new Error(documentDownloadFailureMessage, { cause })
  }
  if (!response.ok) {
    const body = await response.json().catch(() => null)
    const message = body?.error_message
    throw Object.assign(new Error(
      typeof message === 'string' && message.trim() ? message : documentDownloadFailureMessage,
    ), { code: body?.error })
  }

  const contentType = response.headers.get('Content-Type')?.split(';')[0].trim().toLowerCase()
  const extension = fileExtensions.get(contentType)
  if (!extension) throw new Error(documentDownloadFailureMessage)

  const filename = getDownloadFilename(response.headers.get('Content-Disposition'), extension)
  try {
    return { blob: await response.blob(), filename }
  } catch (cause) {
    throw new Error(documentDownloadFailureMessage, { cause })
  }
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

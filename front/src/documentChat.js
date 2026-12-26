import { apiFetch } from './apiFetch.js'

const invalid = () => new Error('잘못된 문서 대화 스트림입니다.')
const hasText = value => typeof value === 'string' && value.trim().length > 0

// Preserve partial UTF-8 characters, CRLF pairs and multi-line data across reads.
async function* readEvents(body) {
  let pending = ''
  let type = ''
  let data = []
  for await (const chunk of body.pipeThrough(new TextDecoderStream('utf-8', { fatal: true }))) {
    pending += chunk
    let end
    while ((end = pending.indexOf('\n')) !== -1) {
      const line = pending.slice(0, end).replace(/\r$/, '')
      pending = pending.slice(end + 1)
      if (line.startsWith('event:')) type = line.slice(6).trim()
      else if (line.startsWith('data:')) data.push(line.slice(5).trimStart())
      else if (!line) {
        if (data.length) {
          let payload
          try {
            payload = JSON.parse(data.join('\n'))
          } catch {
            throw invalid()
          }
          yield { ...payload, type }
        }
        type = ''
        data = []
      }
    }
  }
  throw new Error('문서 대화가 완료되기 전에 연결이 끊겼습니다.')
}

function validate(event, phase) {
  switch (event.type) {
    case 'started': return phase === 'waiting'
    case 'message_delta': return phase !== 'waiting' && hasText(event.text)
    case 'question': return phase !== 'waiting' && hasText(event.question) && event.allowFreeInput === true
      && Array.isArray(event.options) && event.options.every(hasText)
    case 'edit_started': return phase === 'started'
    case 'document_operation': return phase === 'editing' && hasText(event.operation?.type)
    case 'completed': return phase !== 'waiting'
    case 'error': return hasText(event.code)
    default: return false
  }
}

/**
 * One instance per editor. Await send() before saving. onEvent must finish applying
 * each operation before resolving. reset() invalidates pending callbacks on switch.
 * Consumers must check both IDs before writing asynchronously to a shared editor.
 */
export function createDocumentChat({ onEvent, onRestore, onCommit }) {
  let active
  let currentSession
  let history = []

  function stop() {
    active?.abort()
  }

  function reset() {
    stop()
    active = undefined
    currentSession = undefined
    history = []
  }

  async function send(request) {
    const { sessionId, requestId, message } = request
    if (!sessionId || !requestId) throw invalid()
    if (sessionId !== currentSession) reset()
    if (active) throw new Error('진행 중인 문서 대화가 있습니다.')
    currentSession = sessionId
    const controller = new AbortController()
    active = controller
    const { signal } = controller
    const ids = { sessionId, requestId }
    const events = []
    let phase = 'waiting'
    try {
      const response = await apiFetch('/api/documents/chat', {
        method: 'POST', signal, cache: 'no-store',
        headers: { Accept: 'text/event-stream, application/json', 'Content-Type': 'application/json' },
        body: JSON.stringify({ ...request, history }),
      })
      signal.throwIfAborted()
      if (!response.ok) {
        const payload = await response.json().catch(() => null)
        throw Object.assign(new Error('문서 대화 요청에 실패했습니다.'), { status: response.status, code: payload?.error })
      }
      if (!response.body || !/^text\/event-stream(?:;|$)/i.test(response.headers.get('content-type'))) throw invalid()
      for await (const event of readEvents(response.body)) {
        signal.throwIfAborted()
        if (event.sessionId !== sessionId || event.requestId !== requestId) continue
        if (!validate(event, phase)) throw invalid()
        if (event.type === 'started') phase = 'started'
        if (event.type === 'edit_started') phase = 'editing'
        await onEvent(event, signal)
        signal.throwIfAborted()
        if (event.type === 'error') throw Object.assign(new Error('문서 대화 생성 실패'), { code: event.code })
        if (event.type === 'completed') {
          await onCommit(ids, signal)
          signal.throwIfAborted()
          history.push({ message, events })
          return
        }
        if (event.type === 'message_delta' || event.type === 'question') events.push(event)
      }
    } catch (error) {
      controller.abort()
      if (active === controller) await onRestore(ids, error)
      throw error
    } finally {
      if (active === controller) active = undefined
    }
  }

  return { send, stop, reset }
}

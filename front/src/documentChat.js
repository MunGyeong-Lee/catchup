import { apiFetch } from './apiFetch.js'

const invalid = () => new Error('잘못된 문서 대화 스트림입니다.')
const hasText = value => typeof value === 'string' && value.trim().length > 0

// Preserve partial UTF-8 characters, CRLF pairs and multi-line data across reads.
async function* readEvents(body, signal) {
  let pending = ''
  let type = ''
  let data = []
  for await (const chunk of body.pipeThrough(new TextDecoderStream('utf-8', { fatal: true }), { signal })) {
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

  async function send(request, visualTurn) {
    const { sessionId, requestId, message } = request
    if (!sessionId || !requestId) throw invalid()
    if (sessionId !== currentSession) reset()
    if (active) throw new Error('진행 중인 문서 대화가 있습니다.')
    currentSession = sessionId
    const controller = new AbortController()
    active = controller
    const { signal } = controller
    let ids = { sessionId, requestId }
    const events = []

    let diagnostics
    async function renderPage(content) {
      try {
        const page = await visualTurn.render(content, request.selection, signal)
        signal.throwIfAborted()
        if (page.pageId !== request.selection.pageId) throw invalid()
        diagnostics = page.diagnostics
        return page
      } catch {
        signal.throwIfAborted()
        throw new Error('페이지 이미지를 만들지 못했어요. 선택한 페이지의 내용과 첨부 이미지를 확인해 주세요.')
      }
    }

    async function exchange(payload, visualPhase) {
      // Allow the provider's two-minute response and the server's 250-second SSE lifetime.
      const timeout = () => controller.abort(new Error('AI 응답 시간을 초과했어요. 잠시 후 다시 시도해 주세요.'))
      const deadline = setTimeout(timeout, 260_000)
      let idle
      function progress() {
        clearTimeout(idle)
        idle = setTimeout(timeout, 150_000)
      }
      const stopped = Promise.withResolvers()
      const abort = () => stopped.reject(signal.reason)
      signal.addEventListener('abort', abort, { once: true })
      progress()
      try {
        return await Promise.race([receive(payload, visualPhase, progress), stopped.promise])
      } catch (error) {
        signal.throwIfAborted()
        if (error instanceof TypeError) throw new Error('문서 대화 연결이 끊겼어요. 다시 시도해 주세요.', { cause: error })
        throw error
      } finally {
        clearTimeout(deadline)
        clearTimeout(idle)
        signal.removeEventListener('abort', abort)
      }
    }

    async function receive(payload, visualPhase, progress) {
      let phase = 'waiting'
      let edited = false
      let explained = false
      if (visualTurn) {
        const { pageId, pageImage } = await renderPage(payload.content)
        signal.throwIfAborted()
        const visual = { pageId, phase: visualPhase, pageImage, diagnostics }
        payload = { ...payload, context: { ...request.context, visual } }
      }
      const response = await apiFetch('/api/documents/chat', {
        method: 'POST', signal, cache: 'no-store',
        headers: { Accept: 'text/event-stream, application/json', 'Content-Type': 'application/json' },
        body: JSON.stringify({ ...payload, history }),
      })
      signal.throwIfAborted()
      if (!response.ok) {
        const payload = await response.json().catch(() => null)
        throw Object.assign(new Error('문서 대화 요청에 실패했습니다.'), { status: response.status, code: payload?.error })
      }
      if (!response.body || !/^text\/event-stream(?:;|$)/i.test(response.headers.get('content-type'))) throw invalid()
      for await (const event of readEvents(response.body, signal)) {
        signal.throwIfAborted()
        if (event.sessionId !== sessionId || event.requestId !== ids.requestId) continue
        if (!validate(event, phase)) throw invalid()
        progress()
        if (event.type === 'started') phase = 'started'
        if (event.type === 'edit_started') phase = 'editing'
        if (event.type === 'document_operation') edited = true
        if (event.type === 'message_delta') explained = true
        if (visualPhase === 'review' && (event.type === 'question'
          || (event.type === 'completed' && !edited && (!explained || phase === 'editing')))) throw invalid()
        await onEvent(event, signal)
        signal.throwIfAborted()
        if (event.type === 'error') throw Object.assign(new Error('문서 대화 생성 실패'), { code: event.code })
        if (event.type === 'completed') return edited
        if (event.type === 'message_delta') events.push({ ...ids, type: event.type, text: event.text })
        if (event.type === 'question') {
          const { type, question, options, allowFreeInput, guideVersion } = event
          events.push({ ...ids, type, question, options, allowFreeInput, guideVersion })
        }
      }
    }

    try {
      const edited = await exchange(request, 'initial')
      signal.throwIfAborted()
      if (visualTurn && edited) {
        const review = visualTurn.beginReview(ids, crypto.randomUUID())
        ids = { sessionId, requestId: review.requestId }
        const corrected = await exchange({ ...request, ...review }, 'review')
        signal.throwIfAborted()
        if (corrected) {
          await renderPage(visualTurn.currentContent())
          signal.throwIfAborted()
        }
      }
      await onCommit(ids, signal)
      signal.throwIfAborted()
      history.push({ message, events })
      if (visualTurn && edited) return diagnostics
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

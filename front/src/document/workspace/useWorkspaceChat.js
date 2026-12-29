import { useLayoutEffect, useRef, useState } from 'react'
import { createDocumentChat } from '../../documentChat.js'
import { renderVisualPage } from '../editor/renderVisualPage.js'
import { createDocumentOperations } from '../operations/index.js'

const connectionErrors = new Map([
  ['AI_GENERATION_USAGE_LIMIT', 'ChatGPT 사용 한도에 도달했어요. ChatGPT에서 사용량을 확인한 뒤 다시 시도해 주세요.'],
  ['AI_GENERATION_PLAN_ACCESS_REQUIRED', 'AI 설정에서 ChatGPT 연결과 플랜 사용 권한을 확인해 주세요.'],
  ['AI_CONNECTION_NOT_REGISTERED', 'AI 설정에서 ChatGPT 계정을 연결해 주세요.'],
  ['AI_CONNECTION_BUSY', 'ChatGPT 연결 작업이 끝난 뒤 다시 시도해 주세요.'],
  ['AI_CONNECTION_UNAVAILABLE', 'ChatGPT 연결 상태를 확인하지 못했어요. 잠시 후 다시 시도해 주세요.'],
  ['AI_GENERATION_MODEL_UNAVAILABLE', '현재 ChatGPT 계정에서 이 모델을 사용할 수 없어요. 계정과 플랜을 확인해 주세요.'],
])

function visualGuidance(diagnostics) {
  const kinds = new Set(diagnostics.map(item => item.split(' ')[0]))
  const notices = []
  if (kinds.has('clip') || kinds.has('cellClip')) notices.push('글자가 잘리는 곳이 있는지 확인해 주세요.')
  if (kinds.has('cellSize')) notices.push('표의 셀 크기를 확인해 주세요.')
  if (kinds.has('margin')) notices.push('여백을 벗어난 요소가 있어요.')
  if (kinds.has('emptyImage')) notices.push('비어 있는 이미지 영역이 있어요.')
  if (kinds.has('overlap')) notices.push('겹친 요소가 있어요. 의도한 배치라면 그대로 두셔도 돼요.')
  return notices.join(' ')
}

function chatFailure(failure, retry) {
  if (failure.name === 'AbortError') return { text: '대화를 중단했어요.' }
  const guidance = connectionErrors.get(failure.code)
  if (guidance) return { text: guidance, showSettings: true, retry }
  if (failure.code === 'AI_GENERATION_UNAVAILABLE' || failure.code === 'AI_GENERATION_TIMEOUT') {
    return { text: 'ChatGPT 응답을 받지 못했어요. 잠시 후 다시 시도해 주세요.', retry }
  }
  return { text: failure.message }
}

export default function useWorkspaceChat(initialContent, sessionId, setDraft, persistContent, resolveAssetUrl) {
  const resolver = useRef(resolveAssetUrl)
  useLayoutEffect(() => { resolver.current = resolveAssetUrl }, [resolveAssetUrl])
  const turn = useRef(null)
  const [reviewing, setReviewing] = useState(false)
  const [progressPhase, setProgressPhase] = useState(null)
  const persist = useRef(persistContent)
  useLayoutEffect(() => { persist.current = persistContent }, [persistContent])
  const selection = useRef(null)
  const [messages, setMessages] = useState([])
  const [pending, setPending] = useState(false)
  const [error, setError] = useState(null)
  const [operations] = useState(() => createDocumentOperations({
    sessionId, content: initialContent,
  }))

  function publish() {
    const { content } = operations.snapshot()
    setDraft(previous => previous.content === content ? previous : { ...previous, content })
  }

  const [chat] = useState(() => createDocumentChat({
    onEvent(event) {
      if (event.type === 'completed') return
      operations.receive(event.type, event)
      if (event.type === 'edit_started') setProgressPhase('working')
      if (event.type === 'question' || event.type === 'message_delta') setProgressPhase(null)
      if (event.type === 'document_operation') publish()
      if (event.type === 'question') {
        setMessages(previous => [...previous, { text: event.question, options: event.options }])
      }
      if (event.type === 'message_delta') {
        setMessages(previous => {
          const last = previous.at(-1)
          return last?.delta ? previous.with(-1, { delta: true, text: last.text + event.text })
            : [...previous, { delta: true, text: event.text }]
        })
      }
    },
    onCommit(ids) {
      operations.receive('completed', ids)
      publish()
    },
    onRestore(ids) {
      operations.stop(ids)
      publish()
    },
  }))
  useLayoutEffect(() => () => {
    turn.current = null
    chat.reset()
  }, [chat])

  async function send(message, draft, context, retry = null) {
    if (!context.sourcesReady || !message.trim() || turn.current) return
    const token = Symbol()
    turn.current = token
    setError(null)
    let reviewStarted = false
    const requestSelection = retry ? retry.selection : selection.current
    const visual = context.hasReference && requestSelection?.pageId
    try {
      const request = operations.start(crypto.randomUUID(), requestSelection)
      setPending(true)
      setProgressPhase('waiting')
      // Replace the failed response without duplicating the question in the visible conversation.
      setMessages(previous => retry ? previous.slice(0, retry.messageCount) : [...previous, { user: true, text: message }])
      const visualTurn = visual ? {
        currentContent: () => operations.snapshot().content,
        render: (content, target, signal) => renderVisualPage(content, target, resolver.current, signal),
        beginReview(ids, requestId) {
          reviewStarted = true
          setReviewing(true)
          setProgressPhase('working')
          return operations.beginReview(ids, requestId)
        },
      } : null
      const diagnostics = await chat.send({ ...request, documentType: draft.documentType, message,
        context: { structure: context.structure, title: draft.title, sourceIds: draft.sourceIds, templateId: draft.templateId } }, visualTurn)
      if (turn.current === token && diagnostics?.length) {
        const text = visualGuidance(diagnostics)
        if (text) setMessages(previous => [...previous, { text }])
      }
    } catch (failure) {
      if (turn.current !== token) return
      const retryTurn = retry ?? { message, selection: requestSelection, messageCount: messages.length + 1 }
      const guidance = chatFailure(failure, visual ? null : retryTurn)
      if (visual && failure.name !== 'AbortError') guidance.text += ' 레퍼런스와 편집 영역을 확인한 뒤 새로 요청해 주세요.'
      if (reviewStarted) {
        setMessages(previous => previous.slice(0, retryTurn.messageCount))
        guidance.text += ' 검토가 끝나지 않아 이번 AI 수정을 되돌렸어요.'
      }
      setError(guidance)
    } finally {
      if (turn.current === token) {
        setReviewing(false)
        setProgressPhase(null)
        try {
          await persist.current(operations.snapshot().draftContent)
        } finally {
          if (turn.current === token) {
            turn.current = null
            setPending(false)
          }
        }
      }
    }
  }

  const { lockedIds, canUndo, draftContent } = operations.snapshot()
  const workLabel = reviewing ? '편집 결과 검토 중' : '문서 편집 중'
  return {
    progress: progressPhase === 'working' ? workLabel : progressPhase && '답변 준비 중',
    pending, messages, send, error, stop: chat.stop, draftContent,
    retry: error?.retry ? (draft, context) => send(error.retry.message, draft, context, error.retry) : null,
    switchSession(id, content) {
      turn.current = null
      setPending(false)
      setReviewing(false)
      setProgressPhase(null)
      chat.reset()
      operations.switchSession(id, content)
      setMessages([])
      setError(null)
      selection.current = null
    },
    lockedIds,
    select(value) {
      selection.current = value?.pageId && !value.blockId ? { pageId: value.pageId } : value
    },
    edit(content) {
      if (operations.edit(content)) publish()
    },
    undo: canUndo ? () => { operations.undo(); publish() } : null,
  }
}

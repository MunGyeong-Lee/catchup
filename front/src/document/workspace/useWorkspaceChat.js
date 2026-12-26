import { useLayoutEffect, useRef, useState } from 'react'
import { createDocumentChat } from '../../documentChat.js'
import { createDocumentOperations } from '../operations/index.js'

const connectionErrors = new Map([
  ['AI_GENERATION_USAGE_LIMIT', 'ChatGPT 사용 한도에 도달했어요. ChatGPT에서 사용량을 확인한 뒤 다시 시도해 주세요.'],
  ['AI_GENERATION_PLAN_ACCESS_REQUIRED', 'AI 설정에서 ChatGPT 연결과 플랜 사용 권한을 확인해 주세요.'],
  ['AI_CONNECTION_NOT_REGISTERED', 'AI 설정에서 ChatGPT 계정을 연결해 주세요.'],
  ['AI_CONNECTION_BUSY', 'ChatGPT 연결 작업이 끝난 뒤 다시 시도해 주세요.'],
  ['AI_CONNECTION_UNAVAILABLE', 'ChatGPT 연결 상태를 확인하지 못했어요. 잠시 후 다시 시도해 주세요.'],
  ['AI_GENERATION_MODEL_UNAVAILABLE', '현재 ChatGPT 계정에서 이 모델을 사용할 수 없어요. 계정과 플랜을 확인해 주세요.'],
])

function chatFailure(failure, retry) {
  if (failure.name === 'AbortError') return { text: '대화를 중단했어요.' }
  const guidance = connectionErrors.get(failure.code)
  if (guidance) return { text: guidance, showSettings: true, retry }
  if (failure.code === 'AI_GENERATION_UNAVAILABLE' || failure.code === 'AI_GENERATION_TIMEOUT') {
    return { text: 'ChatGPT 응답을 받지 못했어요. 잠시 후 다시 시도해 주세요.', retry }
  }
  return { text: failure.message }
}

export default function useWorkspaceChat(initialContent, sessionId, setDraft, persistContent) {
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
  useLayoutEffect(() => () => chat.reset(), [chat])

  async function send(message, draft, context, retry = null) {
    if (!message.trim() || pending) return
    setError(null)
    const requestSelection = retry ? retry.selection : selection.current
    try {
      const request = operations.start(crypto.randomUUID(), requestSelection)
      setPending(true)
      // Replace the failed response without duplicating the question in the visible conversation.
      setMessages(previous => retry ? previous.slice(0, retry.messageCount) : [...previous, { user: true, text: message }])
      await chat.send({ ...request, documentType: draft.documentType, message,
        context: { structure: context.structure, title: draft.title, sourceIds: draft.sourceIds, templateId: draft.templateId } })
    } catch (failure) {
      setError(chatFailure(failure, retry ?? { message, selection: requestSelection, messageCount: messages.length + 1 }))
    } finally {
      await persist.current(operations.snapshot().draftContent)
      setPending(false)
    }
  }

  const { lockedIds, canUndo, draftContent } = operations.snapshot()
  return {
    pending, messages, send, error, stop: chat.stop, draftContent,
    retry: error?.retry ? (draft, context) => send(error.retry.message, draft, context, error.retry) : null,
    switchSession(id, content) {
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

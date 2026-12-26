import { useLayoutEffect, useRef, useState } from 'react'
import { createDocumentChat } from '../../documentChat.js'
import { createDocumentOperations } from '../operations/index.js'

export default function useWorkspaceChat(initialContent, sessionId, setDraft, persistContent) {
  const persist = useRef(persistContent)
  useLayoutEffect(() => { persist.current = persistContent }, [persistContent])
  const selection = useRef(null)
  const [messages, setMessages] = useState([])
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')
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

  async function send(message, draft, context) {
    if (!message.trim() || pending) return
    setError('')
    try {
      const request = operations.start(crypto.randomUUID(), selection.current)
      setPending(true)
      setMessages(previous => [...previous, { user: true, text: message }])
      await chat.send({ ...request, documentType: draft.documentType, message,
        context: { structure: context.structure, title: draft.title, sourceIds: draft.sourceIds, templateId: draft.templateId } })
    } catch (failure) {
      setError(failure.name === 'AbortError' ? '대화를 중단했어요.' : failure.message)
    } finally {
      await persist.current(operations.snapshot().draftContent)
      setPending(false)
    }
  }

  const { lockedIds, canUndo, draftContent } = operations.snapshot()
  return {
    pending, messages, send, error, stop: chat.stop, draftContent,
    switchSession(id, content) {
      chat.reset()
      operations.switchSession(id, content)
      setMessages([])
      setError('')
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

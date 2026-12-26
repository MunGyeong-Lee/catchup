import { useLayoutEffect, useMemo, useState } from 'react'
import { createDraftStore } from './draftStore.js'

function snapshotDraft({ title, documentType, content, templateId, sourceIds, revision, updatedAt, images }, documentId) {
  return structuredClone({
    documentId, title, documentType, content, templateId, sourceIds, revision, updatedAt, images,
    savedAt: new Date().toISOString(),
  })
}

/**
 * Apply recovery and call dismissRecovery before editing. During streaming,
 * pass only direct edits. Call saveNow after completion or rollback.
 * Capture beginServerSave() before sending and await its callback on success.
 * Only replace the editor when the callback returns true.
 */
export default function useDocumentDraft({ accountId, documentId = null, sessionId }) {
  const [state, setState] = useState(null)
  const scope = useMemo(() => ({ accountId, documentId, sessionId }), [accountId, documentId, sessionId])

  useLayoutEffect(() => {
    if (accountId == null || accountId === '') return
    const store = createDraftStore(accountId, documentId)
    let active = true
    let recovering = true
    let timer
    let generation = 0
    let pendingWrite
    let clearing = false

    function update(fields) {
      if (active) setState(previous => previous?.scope === scope ? { ...previous, ...fields } : previous)
    }

    function cancel() {
      clearTimeout(timer)
      pendingWrite = null
      return ++generation
    }

    function actions() {
      let closed = false
      function enqueue(snapshot, immediate) {
        if (!active || closed || recovering) return false
        const version = cancel()
        const current = () => active && version === generation
        let draft
        try {
          draft = snapshotDraft(snapshot, documentId)
        } catch (error) {
          update({ error })
          return false
        }
        async function write() {
          if (!current()) return false
          clearTimeout(timer)
          try {
            await store.write(draft, current)
            if (current()) update({ error: null })
            return current()
          } catch (error) {
            if (current()) update({ error })
            return false
          }
        }
        pendingWrite = write
        if (immediate) return write()
        timer = setTimeout(write, 1000)
        return true
      }

      async function removeDraft(serverSaved) {
        if (!active || closed || clearing) return false
        clearing = true
        const version = cancel()
        const current = () => active && version === generation
        try {
          await store.remove(current)
          if (!current()) {
            if (active) await pendingWrite?.()
            return false
          }
          recovering = false
          closed = !serverSaved
          update({ recovery: null, error: null, ...(closed && actions()) })
          return true
        } catch (error) {
          if (current()) update({ error })
          throw error
        } finally {
          clearing = false
        }
      }

      return {
        schedule: snapshot => enqueue(snapshot, false),
        saveNow: snapshot => enqueue(snapshot, true),
        discard: () => removeDraft(false),
        beginServerSave() {
          const version = generation
          const allowed = !recovering && !clearing
          return async () => {
            if (!active || closed || !allowed) return false
            if (version === generation) return removeDraft(true)
            await pendingWrite?.()
            return false
          }
        },
        async logout() {
          if (!active || closed) return
          cancel()
          closed = true
          update({ ready: false, recovery: null })
          await store.clearAccount()
        },
        dismissRecovery() {
          if (!active || closed || clearing) return
          recovering = false
          update({ recovery: null })
        },
      }
    }

    function initialize(recovery, error) {
      if (!active) return
      recovering = Boolean(recovery)
      setState({ scope, ready: true, recovery, error, ...actions() })
    }
    store.read().then(
      recovery => initialize(recovery ?? null, null),
      error => initialize(null, error),
    )
    return () => {
      active = false
      cancel()
    }
  }, [scope, accountId, documentId])

  return state?.scope === scope ? state : { ready: false, recovery: null, error: null }
}

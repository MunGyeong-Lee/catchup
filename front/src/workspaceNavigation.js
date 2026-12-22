import { createContext, useCallback, useContext, useLayoutEffect, useRef, useState } from 'react'

export const WorkspaceContext = createContext(null)

function initialLocation(userId) {
  const previous = window.history.state?.catchup
  if (previous?.userId === userId) return previous
  return { userId, index: 0, tab: 'sources', category: '', pages: {}, screen: 'list', id: null }
}

export function useWorkspaceNavigation(userId) {
  const [location, setLocation] = useState(() => initialLocation(userId))
  const current = useRef(location)
  const dirty = useRef(false)
  const setDirty = useCallback(value => { dirty.current = value }, [])
  const restoring = useRef(null)
  const leaving = useRef(false)
  const [pendingDelta, setPendingDelta] = useState(null)

  const navigate = useCallback((changes, replace = false) => {
    const previous = current.current
    const next = { ...previous, ...changes, index: previous.index + (replace ? 0 : 1) }
    if (replace) window.history.replaceState({ ...window.history.state, catchup: next }, '')
    else window.history.pushState({ catchup: next }, '')
    current.current = next
    setLocation(next)
  }, [])

  useLayoutEffect(() => {
    window.history.replaceState({ ...window.history.state, catchup: current.current }, '')
    function onPopState(event) {
      const target = event.state?.catchup
      if (!target || target.userId !== userId) {
        window.location.reload()
        return
      }
      // popstate fires after traversal. Return to the editor entry before asking, keeping its draft mounted.
      const delta = target.index - current.current.index
      if (restoring.current !== null && delta === 0) {
        setPendingDelta(restoring.current)
        restoring.current = null
        return
      }
      if (delta && dirty.current && !leaving.current) {
        restoring.current = delta
        window.history.go(-delta)
        return
      }
      leaving.current = false
      current.current = target
      setLocation(target)
    }
    window.addEventListener('popstate', onPopState)
    return () => window.removeEventListener('popstate', onPopState)
  }, [userId])

  function leave(delta = -1) {
    setPendingDelta(null)
    leaving.current = true
    window.history.go(delta)
  }

  function back() {
    if (dirty.current) setPendingDelta(-1)
    else leave()
  }

  const setPage = useCallback((tab, page) => {
    const previous = current.current
    navigate({ pages: { ...previous.pages, [tab]: page } }, true)
  }, [navigate])

  return { location, navigate, back, leave, setDirty, setPage, pendingDelta, cancel: () => setPendingDelta(null) }
}

export function useListPage(tab) {
  const { location, setPage } = useContext(WorkspaceContext)
  const changePage = useCallback(page => setPage(tab, page), [tab, setPage])
  return [location.pages[tab] ?? 1, changePage]
}

export function useUnsavedChanges(hasChanges) {
  const { setDirty } = useContext(WorkspaceContext)
  useLayoutEffect(() => {
    if (!hasChanges) return
    setDirty(true)
    function warnBeforeUnload(event) {
      event.preventDefault()
      event.returnValue = true
    }
    window.addEventListener('beforeunload', warnBeforeUnload)
    return () => {
      setDirty(false)
      window.removeEventListener('beforeunload', warnBeforeUnload)
    }
  }, [setDirty, hasChanges])
}

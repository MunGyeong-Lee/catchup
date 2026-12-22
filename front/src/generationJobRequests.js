import { apiFetch, requestSessionCheck } from './apiFetch.js'
const pendingStatuses = new Set(['QUEUED', 'RUNNING'])
const terminalStatuses = new Set(['SUCCEEDED', 'FAILED'])
const lookupFailureMessage = '생성 작업 상태를 조회하지 못했어요. 다시 시도해 주세요.'

export async function fetchGenerationJobStatus(jobId, signal) {
  let response
  try {
    response = await apiFetch(`/api/generation-jobs/${encodeURIComponent(jobId)}`, {
      signal, cache: 'no-store',
    })
  } catch (cause) {
    if (signal?.aborted) throw cause
    throw Object.assign(new Error(lookupFailureMessage, { cause }), { retryable: true })
  }

  const body = await response.json().catch(() => null)
  if (!response.ok) {
    throw Object.assign(new Error(body?.error_message || lookupFailureMessage), {
      code: body?.error,
      retryable: response.status >= 500,
    })
  }

  const job = body?.response
  if (body?.error !== null || !job || job.job_id !== jobId ||
      !(pendingStatuses.has(job.status) || terminalStatuses.has(job.status))) {
    throw new Error(lookupFailureMessage)
  }
  return job
}

const collection = '/api/generation-jobs'
const statusNames = { QUEUED: '대기', RUNNING: '생성 중', SUCCEEDED: '완료', FAILED: '실패' }
const failureReasons = {
  CONNECTION_UNAVAILABLE: 'ChatGPT 연결을 확인해 주세요.',
  USAGE_LIMIT_REACHED: 'ChatGPT 사용 한도에 도달했어요.',
  GENERATION_FAILED: '초안을 생성하지 못했어요. 다시 시도해 주세요.',
}

export function describeJob(job) {
  if (job.status === 'FAILED') return { label: '실패', reason: failureReasons[job.failure_reason] ?? failureReasons.GENERATION_FAILED }
  if (job.status === 'SUCCEEDED' && job.application_status === 'OMITTED') {
    return { label: '미반영', reason: '근거가 부족해 기존 내용을 유지했어요.' }
  }
  if (job.status === 'SUCCEEDED' && job.application_status !== 'APPLIED') {
    return { label: '편집 충돌', reason: '생성 중 가이드가 변경되어 초안을 반영하지 않았어요.' }
  }
  return { label: statusNames[job.status] }
}

function validJob(job) {
  return typeof job?.job_id === 'string' && Number.isSafeInteger(job.event_id)
    && (pendingStatuses.has(job.status) || terminalStatuses.has(job.status))
    && typeof job.created_at === 'string'
}

export async function fetchGenerationJobs(pageNumber, signal, pageSize = 20) {
  const query = new URLSearchParams({ page_number: pageNumber, page_size: pageSize })
  const response = await apiFetch(collection + '?' + query, { signal, cache: 'no-store' })
  const payload = await response.json()
  const page = payload?.response
  if (!response.ok || payload.error !== null || page?.pageNumber !== pageNumber || !Array.isArray(page.items)
    || !page.items.every(validJob) || !Number.isInteger(page.totalPages) || page.totalPages < 0) {
    throw new Error('Invalid generation job page')
  }
  return page
}

export function mergeJob(page, job) {
  const current = page.items.find(entry => entry.job_id === job.job_id)
  if (current) {
    if (current.event_id >= job.event_id) return page
    return { ...page, items: page.items.map(item => item === current ? job : item) }
  }
  if (page.pageNumber !== 1) return page
  // Instant can omit fractional seconds; sort its UTC digits before using the job ID as a tie-breaker.
  const timestamp = item => item.created_at.replace(/[.Z]/g, '').padEnd(28, '0')
  const ordered = [...page.items, job].sort((a, b) => timestamp(b).localeCompare(timestamp(a))
    || b.job_id.localeCompare(a.job_id))
  const items = ordered.slice(0, page.pageSize)
  if (!items.includes(job)) return page
  const totalElements = page.totalElements + 1
  return { ...page, items, totalElements, totalPages: Math.ceil(totalElements / page.pageSize) }
}

// Keep cursors and receipt IDs in this application instance only. A new session starts with no replay cursor.
export function createGenerationFeed(notify) {
  const pending = new Map()
  const announced = new Set()
  const listeners = new Set()
  let cursor = null
  let connected = false

  function announce(job) {
    if (!terminalStatuses.has(job.status)) return
    pending.delete(job.job_id)
    if (announced.has(job.job_id)) return
    announced.add(job.job_id)
    const { label, reason } = describeJob(job)
    const title = job.guid_title || '삭제된 가이드'
    const heading = label === '편집 충돌' ? label : '생성 ' + label
    notify(reason ? 'error' : 'success', title + ' · ' + heading + (reason ? ' — ' + reason : ''), job.job_id)
  }

  // An accepted job may finish before this tab receives its first event ID.
  // Reconcile its receipt once on leaving the editor, without replaying unrelated historical results.
  async function reconcile(signal) {
    if (!pending.size) return
    const page = await fetchGenerationJobs(1, signal, 100)
    if (signal.aborted) return
    const found = new Set()
    for (const job of page.items) {
      found.add(job.job_id)
      if (pending.has(job.job_id)) {
        announce(job)
        for (const listener of listeners) listener.job(job)
      }
    }
    for (const [jobId, title] of pending) {
      if (found.has(jobId)) continue
      try {
        const status = await fetchGenerationJobStatus(jobId, signal)
        if (signal.aborted) return
        announce({ job_id: jobId, guid_title: title, status: status.status,
          failure_reason: status.failure?.code, application_status: status.result?.application_status })
      } catch (error) {
        if (signal.aborted) return
        if (error.retryable === false) pending.delete(jobId)
      }
    }
  }

  function connect() {
    const controller = new AbortController()
    const { signal } = controller
    let stream
    let retryTimer
    let retryDelay = 2000
    let recovered = false
    const setConnected = value => {
      if (signal.aborted) return
      connected = value
      for (const listener of listeners) listener.connection(value)
    }
    function recover() {
      if (recovered || signal.aborted) return
      recovered = true
      reconcile(signal).catch(() => {
        // A later ready event or a manual visit to the list can recover outstanding receipts.
        recovered = false
      })
    }
    function openStream() {
      if (signal.aborted) return
      const source = new EventSource(collection + '/events' + (cursor === null ? '' : '?after=' + cursor))
      stream = source
      source.addEventListener('ready', event => {
        if (signal.aborted || source !== stream) return
        const id = Number(event.lastEventId || event.data)
        if (Number.isSafeInteger(id)) cursor = id
        retryDelay = 2000
        setConnected(true)
        recover()
      })
      source.addEventListener('job', event => {
        if (signal.aborted || source !== stream) return
        let job
        try {
          job = JSON.parse(event.data)
        } catch {
          return
        }
        if (!validJob(job)) return
        cursor = Math.max(cursor ?? 0, job.event_id)
        announce(job)
        for (const listener of listeners) listener.job(job)
      })
      source.onerror = () => {
        if (signal.aborted || source !== stream) return
        setConnected(false)
        // EventSource handles network interruptions with Last-Event-ID. An HTTP error can stop it entirely.
        if (source.readyState !== EventSource.CLOSED) return
        requestSessionCheck()
        stream = null
        retryTimer = setTimeout(openStream, retryDelay)
        retryDelay = Math.min(retryDelay * 2, 30000)
      }
    }
    openStream()
    return () => {
      controller.abort()
      connected = false
      clearTimeout(retryTimer)
      stream?.close()
    }
  }

  return {
    connect,
    accept(jobId, title) { pending.set(jobId, title) },
    reconcilePage(page) {
      for (const item of page.items) if (pending.has(item.job_id)) announce(item)
    },
    isConnected: () => connected,
    subscribe(listener) {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
  }
}

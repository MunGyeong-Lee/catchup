const pendingStatuses = new Set(['QUEUED', 'RUNNING'])
const terminalStatuses = new Set(['SUCCEEDED', 'FAILED'])
const lookupFailureMessage = '생성 작업 상태를 조회하지 못했어요. 다시 시도해 주세요.'

export async function fetchGenerationJobStatus(jobId, signal) {
  let response
  try {
    response = await fetch(`/api/generation-jobs/${encodeURIComponent(jobId)}`, {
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

/**
 * Polls one job per instance. Start fetches immediately and ignores repeated starts
 * for the same job until stopped. Stop cancels local observation on exit.
 * Network and server errors pause polling until retry is called.
 */
export function createGenerationJobPoller({ onStatus, onError, intervalMs = 2000 }) {
  let currentJob

  async function poll(job) {
    job.canRetry = false

    let status
    try {
      status = await fetchGenerationJobStatus(job.id, job.controller.signal)
    } catch (error) {
      if (currentJob !== job) return
      job.canRetry = error.retryable === true
      onError(error)
      return
    }

    if (currentJob !== job) return
    onStatus(status)
    if (currentJob === job && pendingStatuses.has(status.status)) {
      job.timer = setTimeout(() => poll(job), intervalMs)
    }
  }

  function stop() {
    const job = currentJob
    if (!job) return
    currentJob = undefined
    clearTimeout(job.timer)
    job.controller.abort()
  }

  return {
    start(jobId) {
      if (currentJob?.id === jobId) return
      stop()
      currentJob = { id: jobId, controller: new AbortController(), canRetry: false }
      void poll(currentJob)
    },
    stop,
    retry() {
      if (currentJob?.canRetry) void poll(currentJob)
    },
  }
}

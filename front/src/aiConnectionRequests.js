const connectionPath = '/api/ai/connection'
const pendingOperations = new Set(['SIGNING_IN', 'DISCONNECTING'])
const operationStatuses = new Set([...pendingOperations, 'IDLE', 'SUCCEEDED', 'CANCELED', 'FAILED'])
const connectionStatuses = new Set([
  'NOT_REGISTERED', 'READY', 'REFRESH_REQUIRED', 'PLAN_USAGE_DISABLED', 'SIGN_IN_REQUIRED',
  'REVOCATION_UNCONFIRMED', 'REVOKED',
])
class AiConnectionForbiddenError extends Error {}

const requests = {
  status: { method: 'GET', path: connectionPath, expectedStatus: 200 },
  connect: { method: 'POST', path: connectionPath, expectedStatus: 202 },
  reauthenticate: { method: 'POST', path: `${connectionPath}/reauthentication`, expectedStatus: 202 },
  reset: { method: 'DELETE', path: `${connectionPath}/registration`, expectedStatus: 200 },
  disconnect: { method: 'DELETE', path: connectionPath, expectedStatus: 200 },
}

export function isAiConnectionPending(status) {
  return pendingOperations.has(status?.operationStatus)
}

async function requestAiConnection(action, signal, signInId) {
  const { method, path, expectedStatus } = action === 'cancel'
    ? { method: 'DELETE', path: `${connectionPath}/sign-ins/${signInId}`, expectedStatus: 200 }
    : requests[action]
  const headers = method === 'GET' ? undefined : { 'X-Catchup-Request': '1' }
  const response = await fetch(path, { method, headers, cache: 'no-store', signal })
  const body = await response.json().catch(() => null)
  if (response.status === 403 && body?.error === 'AI_CONNECTION_FORBIDDEN') {
    throw new AiConnectionForbiddenError()
  }
  if (method !== 'GET' && response.status === 409 && body?.error === 'AI_CONNECTION_BUSY') {
    if (action === 'reset') throw new Error('Connection management in progress')
    return requestAiConnection('status', signal)
  }

  const status = body?.response
  if (response.status !== expectedStatus || body?.error !== null ||
      !connectionStatuses.has(status?.connectionStatus) || !operationStatuses.has(status?.operationStatus) ||
      typeof status.generationAvailable !== 'boolean') {
    throw new Error('Invalid AI connection response')
  }
  const { connectionStatus, operationStatus, generationAvailable } = status
  if (action === 'reset' && connectionStatus !== 'NOT_REGISTERED') throw new Error('Registration was not cleared')
  const result = { connectionStatus, operationStatus, generationAvailable }
  if (status.usageLimitReached === true) result.usageLimitReached = true
  if (operationStatus === 'SIGNING_IN' && status.signInId != null) {
    if (typeof status.signInId !== 'string' || !/^[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}$/i.test(status.signInId)
        || !Number.isSafeInteger(status.signInExpiresAt)) {
      throw new Error('Invalid sign-in attempt')
    }
    result.signInId = status.signInId
    result.signInExpiresAt = status.signInExpiresAt
  }
  return result
}

export function observeAiConnection(onChange) {
  const controller = new AbortController()
  const { signal } = controller
  let status = null
  let activeRequest = null
  let timer = setTimeout(() => run('status'), 0)

  async function run(action, signInId) {
    if (signal.aborted || activeRequest) return
    if (action === 'cancel') {
      if (!signInId || status?.signInId !== signInId) return
    } else if (action !== 'status' && isAiConnectionPending(status)) return
    clearTimeout(timer)
    activeRequest = action
    onChange({ status, action, error: null })
    try {
      status = await requestAiConnection(action, signal, signInId)
      if (signal.aborted) return
      onChange({ status, action: null, error: null })
      if (isAiConnectionPending(status)) timer = setTimeout(() => run('status'), 2000)
      return status
    } catch (error) {
      const reason = error instanceof AiConnectionForbiddenError ? 'forbidden' : action
      if (!signal.aborted) onChange({ status, action: null, error: reason })
    } finally {
      activeRequest = null
    }
  }

  return {
    run,
    stop() {
      clearTimeout(timer)
      controller.abort()
    },
  }
}

const connectionPath = '/api/ai/connection'
const pendingOperations = new Set(['SIGNING_IN', 'DISCONNECTING'])
const operationStatuses = new Set([...pendingOperations, 'IDLE', 'SUCCEEDED', 'CANCELED', 'FAILED'])
const connectionStatuses = new Set([
  'NOT_REGISTERED', 'READY', 'REFRESH_REQUIRED', 'PLAN_USAGE_DISABLED', 'SIGN_IN_REQUIRED',
  'REVOCATION_UNCONFIRMED', 'REVOKED',
])
const requests = {
  status: { method: 'GET', path: connectionPath, expectedStatus: 200 },
  connect: { method: 'POST', path: connectionPath, expectedStatus: 202 },
  reauthenticate: { method: 'POST', path: `${connectionPath}/reauthentication`, expectedStatus: 202 },
  disconnect: { method: 'DELETE', path: connectionPath, expectedStatus: 200 },
}

export function isAiConnectionPending(status) {
  return pendingOperations.has(status?.operationStatus)
}

async function requestAiConnection(action, signal) {
  const { method, path, expectedStatus } = requests[action]
  const headers = method === 'GET' ? undefined : { 'X-Catchup-Request': '1' }
  const response = await fetch(path, { method, headers, cache: 'no-store', signal })
  const body = await response.json().catch(() => null)
  if (method !== 'GET' && response.status === 409 && body?.error === 'AI_CONNECTION_BUSY') {
    return requestAiConnection('status', signal)
  }

  const status = body?.response
  if (response.status !== expectedStatus || body?.error !== null ||
      !connectionStatuses.has(status?.connectionStatus) || !operationStatuses.has(status?.operationStatus) ||
      typeof status.generationAvailable !== 'boolean') {
    throw new Error('Invalid AI connection response')
  }
  const { connectionStatus, operationStatus, generationAvailable } = status
  return { connectionStatus, operationStatus, generationAvailable }
}

export function observeAiConnection(onChange) {
  const controller = new AbortController()
  const { signal } = controller
  let status = null
  let activeRequest = null
  let timer = setTimeout(() => run('status'), 0)

  async function run(action) {
    if (signal.aborted || activeRequest || (action !== 'status' && isAiConnectionPending(status))) return
    clearTimeout(timer)
    activeRequest = action
    onChange({ status, action, error: null })
    try {
      status = await requestAiConnection(action, signal)
      if (signal.aborted) return
      onChange({ status, action: null, error: null })
      if (isAiConnectionPending(status)) timer = setTimeout(() => run('status'), 2000)
    } catch {
      if (!signal.aborted) onChange({ status, action: null, error: action })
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

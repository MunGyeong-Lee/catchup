const writes = new Set(['POST', 'PUT', 'PATCH', 'DELETE'])
const sessionEvents = new EventTarget()
let sessionRevision = 0

// A late response belonging to a previous account cannot end the next session.
export function resetSessionRevision() {
  sessionRevision++
}

export function observeSession(onExpired, onCheck) {
  sessionEvents.addEventListener('expired', onExpired)
  sessionEvents.addEventListener('check', onCheck)
  return () => {
    sessionEvents.removeEventListener('expired', onExpired)
    sessionEvents.removeEventListener('check', onCheck)
  }
}

export function requestSessionCheck() {
  sessionEvents.dispatchEvent(new Event('check'))
}

// Use fetch's same-origin cookie policy. Never set Content-Type for FormData.
export async function apiFetch(path, options = {}) {
  if (!path.startsWith('/api/')) throw new Error('Expected a local API path')
  const revision = sessionRevision
  const request = writes.has(options.method?.toUpperCase())
    ? { ...options, headers: { ...options.headers, 'X-Catchup-Request': '1' } }
    : options
  const response = await fetch(path, request)
  if (revision !== sessionRevision) throw new DOMException('Session changed', 'AbortError')
  if (response.status === 401 && !path.startsWith('/api/auth/')) {
    sessionEvents.dispatchEvent(new Event('expired'))
  }
  return response
}

export function isSessionAccount(account) {
  return Boolean(account?.user_id && (account.email === null || (typeof account.email === 'string' && account.email.trim()))
    && Number.isFinite(Date.parse(account.expires_at)))
}

export async function requestAccount(action, credentials, signal) {
  const options = { method: action === 'me' ? 'GET' : 'POST', cache: 'no-store', signal }
  if (credentials) {
    options.headers = { 'Content-Type': 'application/json' }
    options.body = JSON.stringify(credentials)
  }
  const response = await apiFetch('/api/auth/' + action, options)
  if (response.status === 401 && (action === 'me' || action === 'logout')) return null
  const payload = await response.json()
  if (response.status !== (action === 'signup' ? 201 : 200) || payload.error !== null) {
    throw Object.assign(new Error('Account request failed'), { code: payload.error })
  }
  if (action === 'logout' && payload.response === null) return null
  const account = payload.response
  if (action === 'signup' ? !account?.user_id || !account.email : !isSessionAccount(account)) {
    throw new Error('Invalid account response')
  }
  return account
}

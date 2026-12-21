import { apiFetch, isSessionAccount, requestSessionCheck } from './apiFetch.js'

export const providerNames = { KAKAO: '카카오', GOOGLE: 'Google', NAVER: '네이버' }
const providerOrigins = {
  GOOGLE: 'https://accounts.google.com', KAKAO: 'https://kauth.kakao.com', NAVER: 'https://nid.naver.com',
}
const base = '/api/auth/social'
const failed = '소셜 인증을 처리할 수 없어요. 잠시 후 다시 시도해 주세요.'

async function requestSocial(path, options) {
  let response, payload
  try {
    response = await apiFetch(base + path, { cache: 'no-store', ...options })
    if (response.status === 401) requestSessionCheck()
    payload = await response.json()
  } catch {
    throw new Error(failed)
  }
  if (!response.ok || payload.error !== null) throw new Error(payload.error_message || failed)
  return payload.response
}

export async function fetchSocialProviders(signal) {
  const settings = await requestSocial('', { signal })
  if (!Array.isArray(settings?.items) || typeof settings.password_enabled !== 'boolean') throw new Error(failed)
  const items = Object.keys(providerNames).map(provider => {
    const item = settings.items.find(entry => entry.provider === provider)
    if (typeof item?.linked !== 'boolean' || typeof item.configured !== 'boolean') throw new Error(failed)
    return item
  })
  return { items, passwordEnabled: settings.password_enabled }
}

export async function startSocial(provider, action) {
  const result = await requestSocial('/' + provider.toLowerCase() + '/' + action, { method: 'POST' })
  const url = URL.parse(result?.authorization_url)
  if (!url || url.origin !== providerOrigins[provider] || url.username || url.password) throw new Error(failed)
  window.location.assign(url.href)
}

export function unlinkSocial(provider) {
  return requestSocial('/' + provider.toLowerCase(), { method: 'DELETE' })
}

// Remove OAuth parameters from browser history before rendering the app. Never persist or log the code.
export function readSocialCallback(location, history) {
  const match = /^\/oauth\/(kakao|google|naver)\/callback$/.exec(location.pathname)
  if (!match) return null
  const query = new URLSearchParams(location.search)
  history.replaceState(null, '', '/')
  const single = key => query.getAll(key).length === 1 ? query.get(key) : null
  const code = single('code')
  const error = single('error')
  const state = single('state')
  const valid = state && (code && !query.has('error') || error && !query.has('code'))
  return { provider: match[1], payload: valid ? { state, code, error } : null }
}

export async function finishSocial(callback, signal) {
  if (!callback.payload) throw new Error('인증 응답이 올바르지 않아요. 다시 시작해 주세요.')
  const account = await requestSocial('/' + callback.provider + '/callback', {
    signal, method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(callback.payload),
  })
  if (callback.payload.state.startsWith('withdraw.') && account?.token) return { token: account.token }
  if (account?.merge_token && account.provider === callback.provider.toUpperCase() &&
      account.current && account.incoming && Number.isFinite(Date.parse(account.expires_at))) {
    return { merge: account }
  }
  if (!isSessionAccount(account)) throw new Error(failed)
  return account
}

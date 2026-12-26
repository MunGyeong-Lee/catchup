import { useCallback, useEffect, useRef, useState } from 'react'
import { observeSession, requestAccount, resetSessionRevision } from './apiFetch.js'
import { SessionContext } from './sessionContext.js'
import { clearAccountDrafts } from './document/drafts/draftStore.js'
import { SocialAccounts, SocialLogin } from './SocialAccounts.jsx'
import { fetchSocialProviders, finishSocial, providerNames, startSocial } from './socialRequests.js'
import catchupBottle from './assets/catchup-bottle.png'
import AccountMerge from './AccountMerge.jsx'
import AccountField from './AccountField.jsx'
import './SessionGate.css'

const rememberedEmailKey = 'catchup.rememberedEmail'
const documentsEnabled = import.meta.env.VITE_CATCHUP_DOCUMENTS_ENABLED === 'true'

function readRememberedEmail() {
  try {
    return localStorage.getItem(rememberedEmailKey) || ''
  } catch {
    return ''
  }
}

function rememberEmail(email) {
  try {
    if (email) localStorage.setItem(rememberedEmailKey, email)
    else localStorage.removeItem(rememberedEmailKey)
  } catch {
    // Browser storage may be disabled. Login must still work.
  }
}

const expiredMessage = '로그인 시간이 만료됐어요. 다시 로그인해 주세요.'
const accountErrors = {
  EMAIL_ALREADY_REGISTERED: '이미 가입한 이메일이에요. 로그인해 주세요.',
  INVALID_CREDENTIALS: '이메일 또는 비밀번호가 올바르지 않아요.',
  INVALID_REQUEST: '이메일과 비밀번호를 확인해 주세요.',
}

function AccountForm({ onLogin, message }) {
  const [signup, setSignup] = useState(false)
  const [name, setName] = useState('')
  const [email, setEmail] = useState(readRememberedEmail)
  const [remember, setRemember] = useState(Boolean(email))
  const [password, setPassword] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState(message)

  async function loginWithSocial(provider) {
    if (busy) return
    setBusy(true)
    setError('')
    setNotice('')
    try {
      await startSocial(provider, 'login')
    } catch (failure) {
      setError(failure.message)
      setBusy(false)
    }
  }

  async function submit(event) {
    event.preventDefault()
    if (busy) return
    setError('')
    setNotice('')
    if (!password.trim() || password.length < 10 || password.length > 128) {
      setError('비밀번호는 공백만 사용할 수 없고 10~128자여야 해요.')
      return
    }
    setBusy(true)
    try {
      const credentials = { email: email.trim(), password }
      if (signup && name.trim()) credentials.name = name.trim()
      const account = await requestAccount(signup ? 'signup' : 'login', credentials)
      if (signup) {
        setNotice('가입이 완료됐어요. 새 계정으로 로그인해 주세요.')
        setSignup(false)
        setPassword('')
      } else {
        if (remember) rememberEmail(account.email)
        onLogin(account)
      }
    } catch (failure) {
      setError(accountErrors[failure.code] ?? '요청을 처리할 수 없어요. 잠시 후 다시 시도해 주세요.')
    } finally {
      setBusy(false)
    }
  }

  return <form onSubmit={submit} className="session-form">
    <h1>{signup ? '회원가입' : '로그인'}</h1>
    <div className="account-fields" key={signup ? 'signup' : 'login'}>
      {signup && <AccountField name="name" label="이름 또는 닉네임 (선택)" value={name} onChange={setName} busy={busy} />}
      <AccountField name="email" label="이메일" value={email} onChange={setEmail} busy={busy} />
      <AccountField name="password" label="비밀번호" value={password} onChange={setPassword}
        signup={signup} busy={busy} />
    </div>
    {!signup && <label className="remember-email">
      <input type="checkbox" checked={remember} disabled={busy} onChange={event => {
        setRemember(event.target.checked)
        if (!event.target.checked) rememberEmail('')
      }} />
      아이디 기억하기
    </label>}
    {signup && <small>10~128자, 공백만 입력할 수 없어요.</small>}
    {error && <p role="alert">{error}</p>}
    {notice && <p role="status">{notice}</p>}
    <button type="submit" className="button-large button-primary" disabled={busy}>
      {busy ? '처리 중…' : signup ? '회원가입' : '로그인'}
    </button>
    <div className="account-switch">
      {signup ? '이미 계정이 있으신가요?' : '아직 계정이 없으신가요?'}
      <button type="button" disabled={busy} onClick={() => {
        setSignup(!signup)
        setError('')
        setNotice('')
        setName('')
        setEmail(signup ? readRememberedEmail() : '')
        setRemember(signup && Boolean(readRememberedEmail()))
        setPassword('')
      }}>{signup ? '로그인으로 돌아가기' : '회원가입'}</button>
    </div>
    {!signup && <SocialLogin busy={busy} onStart={loginWithSocial} />}
  </form>
}

export default function SessionGate({ children, takeSocialCallback }) {
  const [session, setSession] = useState(null)
  const [loggingOut, setLoggingOut] = useState(false)
  const [logoutFailed, setLogoutFailed] = useState(false)
  const [showSocial, setShowSocial] = useState(false)
  const check = useRef(null)
  const channel = useRef(null)
  const previousAccount = useRef(null)

  const replaceSession = useCallback(next => {
    check.current?.abort()
    resetSessionRevision()
    // A null state only starts verification. Wait for its result before clearing a live account.
    if (next && documentsEnabled) {
      const previous = previousAccount.current
      previousAccount.current = next.user
      if (previous && (previous.user_id !== next.user?.user_id || previous.expires_at !== next.user?.expires_at)) {
        clearAccountDrafts(previous.user_id).catch(() => {
          window.alert('이 브라우저의 임시 저장본을 삭제하지 못했어요. 공용 기기라면 사이트 데이터를 지워 주세요.')
        })
      }
    }
    setSession(next)
    setShowSocial(false)
    setLogoutFailed(false)
  }, [])

  const user = session?.user
  useEffect(() => {
    if (!user || user.name || user.email || user.providerLabel) return
    const controller = new AbortController()
    fetchSocialProviders(controller.signal).then(({ items }) => {
      const linked = items.find(item => item.linked)
      if (!linked || controller.signal.aborted) return
      const providerLabel = providerNames[linked.provider] + ' 사용자'
      setSession(current => current?.user === user ? { ...current, user: { ...user, providerLabel } } : current)
    }).catch(() => {
      // Keep the generic account label when provider settings are unavailable.
    })
    return () => controller.abort()
  }, [user])

  const verify = useCallback(async () => {
    check.current?.abort()
    const controller = new AbortController()
    check.current = controller
    const callback = takeSocialCallback()
    let message = ''
    if (callback) {
      try {
        const account = await finishSocial(callback, controller.signal)
        if (controller.signal.aborted) return
        if (account.token || account.merge) {
          const current = await requestAccount('me', null, controller.signal)
          if (controller.signal.aborted) return
          replaceSession(current ? { user: current } : { message: expiredMessage })
          if (current) setShowSocial(account)
          return
        }
        const text = providerNames[callback.provider.toUpperCase()] + ' 인증을 완료했어요.'
        replaceSession({ user: account, initialToast: { id: 'social', kind: 'success', text } })
        channel.current.postMessage('changed')
        return
      } catch (failure) {
        if (controller.signal.aborted) return
        message = failure.message
      }
    }
    try {
      const current = await requestAccount('me', null, controller.signal)
      if (controller.signal.aborted) return
      if (user && current?.user_id === user.user_id && current.expires_at === user.expires_at) return
      const initialToast = message ? { id: 'social', kind: 'error', text: message } : null
      replaceSession(current ? { user: current, initialToast } : { message: user ? expiredMessage : message })
    } catch {
      if (!controller.signal.aborted && !user) setSession({ error: true })
    }
  }, [replaceSession, takeSocialCallback, user])

  useEffect(() => {
    const broadcast = new BroadcastChannel('catchup-session')
    channel.current = broadcast
    broadcast.onmessage = () => replaceSession(null)
    return () => broadcast.close()
  }, [replaceSession])

  useEffect(() => {
    const startup = session === null ? setTimeout(verify, 0) : null
    return () => {
      clearTimeout(startup)
      check.current?.abort()
    }
  }, [session, verify])

  useEffect(() => {
    const restore = event => { if (event.persisted) replaceSession(null) }
    window.addEventListener('pageshow', restore)
    return () => window.removeEventListener('pageshow', restore)
  }, [replaceSession])

  useEffect(() => {
    if (!user) return
    const expire = () => replaceSession({ message: expiredMessage })
    const unsubscribe = observeSession(expire, verify)
    const timer = setTimeout(expire, Math.max(0, Date.parse(user.expires_at) - Date.now()))
    return () => {
      clearTimeout(timer)
      unsubscribe()
    }
  }, [user, replaceSession, verify])

  async function logout() {
    if (loggingOut) return
    setLoggingOut(true)
    setLogoutFailed(false)
    try {
      await requestAccount('logout')
      replaceSession({ message: '로그아웃했어요.' })
      channel.current.postMessage('changed')
    } catch {
      setLogoutFailed(true)
    } finally {
      setLoggingOut(false)
    }
  }

  if (user) {
    const sessionKey = documentsEnabled ? user.user_id + ':' + user.expires_at : user.user_id
    return <SessionContext.Provider key={sessionKey + (session.merged ? '-merged' : '')} value={{
      user, logout, loggingOut, logoutFailed, initialToast: session.initialToast, openSocial: () => setShowSocial(true),
    }}>
      {children}
      {showSocial?.merge && <AccountMerge preview={showSocial.merge} email={user.email}
        onClose={() => setShowSocial(false)} onMerged={provider => {
          replaceSession({ user, merged: true, initialToast: {
            id: 'merged', kind: 'success', text: provider + ' 계정을 통합했어요.',
          } })
          channel.current.postMessage('changed')
        }} />}
      {showSocial && !showSocial.merge && <SocialAccounts user={user} initialToken={showSocial.token} onClose={() => setShowSocial(false)}
        onWithdrawn={pending => {
          if (user.email && readRememberedEmail() === user.email) rememberEmail('')
          replaceSession({ message: pending ? '탈퇴했어요. 남은 파일은 자동으로 다시 정리해요.' : '계정과 자료를 영구 삭제했어요.' })
          channel.current.postMessage('changed')
        }} />}
    </SessionContext.Provider>
  }
  return <main className="session-page">
    <section className="session-panel">
      <div className="career-brand"><img src={catchupBottle} alt="" /><strong>Catchup</strong></div>
      {!session ? <p role="status">로그인 상태를 확인하고 있어요.</p>
        : session.error ? <>
          <p role="alert">로그인 상태를 확인할 수 없어요.</p>
          <button type="button" onClick={() => setSession(null)}>다시 시도</button>
        </> : <AccountForm message={session.message} onLogin={account => {
          replaceSession({ user: account })
          channel.current.postMessage('changed')
        }} />}
    </section>
  </main>
}

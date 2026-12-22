import { useEffect, useRef, useState } from 'react'
import { fetchSocialProviders, providerNames, startSocial, unlinkSocial } from './socialRequests.js'
import Withdrawal from './Withdrawal.jsx'
import './SocialAccounts.css'

function useProviders() {
  const [settings, setSettings] = useState(null)
  const [attempt, setAttempt] = useState(0)
  useEffect(() => {
    const controller = new AbortController()
    const { signal } = controller
    fetchSocialProviders(signal).then(data => {
      if (!signal.aborted) setSettings(data)
    }).catch(() => {
      if (!signal.aborted) setSettings({ failed: true })
    })
    return () => controller.abort()
  }, [attempt])
  return [settings, () => { setSettings(null); setAttempt(count => count + 1) }]
}

function ProviderMark({ provider }) {
  return <span aria-hidden="true" className="provider-mark" data-provider={provider}>
    {provider === 'KAKAO'
      ? <svg width="17" height="17" viewBox="0 0 24 24" fill="currentColor">
        <path d="M12 3C6 3 1.5 6.7 1.5 11c0 3 2 5.4 5.1 6.9l-1.1 4c-.1.4.2.6.6.4l4.7-3.3L12 19c5.8 0 10.5-3.6 10.5-8S17.8 3 12 3Z" />
      </svg>
      : provider === 'NAVER' ? 'N' : 'G'}
  </span>
}

function LoadingProviders({ failed, retry }) {
  return failed ? <div className="provider-load">
    <p role="alert">소셜 로그인 설정을 불러오지 못했어요.</p>
    <button type="button" onClick={retry}>다시 시도</button>
  </div> : <p role="status">소셜 로그인 설정을 확인하고 있어요.</p>
}

export function SocialLogin({ busy, onStart }) {
  const [settings, retry] = useProviders()
  if (!settings?.items) return <LoadingProviders failed={settings?.failed} retry={retry} />
  return <section className="social-login" aria-label="소셜 로그인">
    <div className="provider-divider">소셜 계정으로 계속하기</div>
    {settings.items.some(item => item.configured) &&
      <small>기존 회원은 로그인 후 ‘계정 연동’에서 연결하세요.<br />처음 이용하면 별도 계정이 만들어져요.</small>}
    <div className="provider-options">
      {settings.items.map(({ provider, configured }) => (
        <button key={provider} type="button" data-provider={provider} disabled={!configured || busy}
          aria-label={providerNames[provider] + '로 계속하기'} onClick={() => onStart(provider)}>
          <ProviderMark provider={provider} />
          <span>{providerNames[provider]}</span>
          {!configured && <small>준비 중</small>}
        </button>
      ))}
    </div>
    {settings.items.every(item => !item.configured) &&
      <small>아직 소셜 로그인을 사용할 수 없어요. 이메일로 로그인해 주세요.</small>}
  </section>
}

export function SocialAccounts({ user, onClose, initialToken, onWithdrawn }) {
  const [withdrawing, setWithdrawing] = useState(Boolean(initialToken))
  const ref = useRef(null)
  const [settings, retry] = useProviders()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [confirm, setConfirm] = useState(null)
  const [message, setMessage] = useState('')
  useEffect(() => {
    const dialog = ref.current
    dialog.showModal()
    return () => dialog.close()
  }, [])

  async function changeLink(provider, unlink) {
    if (busy) return
    setBusy(true)
    setError('')
    setMessage('')
    try {
      if (!unlink) return await startSocial(provider, 'link')
      await unlinkSocial(provider)
      setConfirm(null)
      setMessage(providerNames[provider] + ' 연동을 해제했어요.')
      retry()
      setBusy(false)
    } catch (failure) {
      setError(failure.message)
      setBusy(false)
    }
  }

  const singleLogin = settings?.items && !settings.passwordEnabled && settings.items.filter(item => item.linked).length === 1
  return <dialog ref={ref} className="social-dialog" aria-labelledby="social-account-title"
    onCancel={event => { event.preventDefault(); if (!busy) onClose() }}>
    <h2 id="social-account-title">{withdrawing ? '회원 탈퇴' : '소셜 계정 연동'}</h2>
    <p className="social-owner">{[user.name, user.email].filter(Boolean).join(' · ') || user.providerLabel || '내 계정'}</p>
    {withdrawing ? (settings?.items
      ? <Withdrawal {...{ settings, initialToken, onClose, onWithdrawn, busy, setBusy }} />
      : <LoadingProviders failed={settings?.failed} retry={retry} />) : confirm ? <>
      <p>{providerNames[confirm]} 연동을 해제할까요? 다시 연결하기 전까지 이 로그인 방법을 사용할 수 없어요.</p>
      <div className="social-actions">
        <button type="button" disabled={busy} onClick={() => { setConfirm(null); setError('') }}>취소</button>
        <button type="button" className="button-danger" disabled={busy} onClick={() => changeLink(confirm, true)}>
          연동 해제 확인
        </button>
      </div>
    </> : <>
      <p>연동하면 같은 자료와 문서를 사용할 수 있어요. 인증 화면으로 이동하기 전에 편집 중인 내용을 저장해 주세요.</p>
      {!settings?.items ? <LoadingProviders failed={settings?.failed} retry={retry} />
        : settings.items.map(({ provider, configured, linked }) => (
          <div key={provider} className="social-row">
            <ProviderMark provider={provider} />
            <div><strong>{providerNames[provider]}</strong>
              <small>{linked ? '연동됨' : configured ? '연동 안 됨' : '서비스 설정 필요'}</small></div>
            <button type="button" disabled={busy || (linked ? singleLogin : !configured)}
              aria-label={providerNames[provider] + (linked ? ' 연동 해제' : ' 연동')}
              className={linked ? 'button-muted' : ''}
              onClick={() => linked ? setConfirm(provider) : changeLink(provider, false)}>
              {linked ? '연동 해제' : '연동'}
            </button>
          </div>
        ))}
      {singleLogin && <small>다른 로그인 방법을 추가한 뒤 마지막 연동을 해제할 수 있어요.</small>}
    </>}
    {message && <p role="status">{message}</p>}
    {error && <p role="alert">{error}</p>}
    {!withdrawing && !confirm && <div className="social-footer">
      <button className="button-muted" disabled={busy} type="button" onClick={onClose}>닫기</button>
      <button type="button" className="withdrawal-start" disabled={busy || !settings?.items}
        onClick={() => { setWithdrawing(true); setError(''); setMessage('') }}>회원 탈퇴</button>
    </div>}
  </dialog>
}

import { useState } from 'react'
import { apiFetch, requestSessionCheck } from './apiFetch.js'
import { providerNames, startSocial } from './socialRequests.js'

async function requestWithdrawal(action, data) {
  const response = await apiFetch('/api/auth/withdrawal/' + action, {
    method: 'POST', cache: 'no-store', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(data),
  })
  if (response.status === 401) requestSessionCheck()
  const payload = await response.json()
  if (!response.ok || payload.error !== null) {
    throw Object.assign(new Error(payload.error_message), { code: payload.error })
  }
  return { token: payload.response?.token, pending: response.status === 202 }
}

export default function Withdrawal({ settings, initialToken, onClose, onWithdrawn, busy, setBusy }) {
  const [token, setToken] = useState(initialToken)
  const [error, setError] = useState('')
  const [agreed, setAgreed] = useState(false)
  const providers = settings.items.filter(item => item.linked && item.configured)

  async function submit(event, provider) {
    event.preventDefault()
    if (busy) return
    setBusy(true)
    setError('')
    try {
      if (token && agreed) {
        const result = await requestWithdrawal('confirm', { token, confirmation: 'DELETE' })
        onWithdrawn(result.pending)
      } else if (provider) {
        await startSocial(provider, 'withdrawal')
      } else if (!token && settings.passwordEnabled) {
        const password = event.currentTarget.elements.password.value
        event.currentTarget.reset()
        const result = await requestWithdrawal('password', { password })
        if (!result.token) throw new Error()
        setToken(result.token)
      }
    } catch (failure) {
      if (failure.code === 'WITHDRAWAL_INVALID') {
        setToken(null)
        setAgreed(false)
      }
      setError(failure.code ? failure.message : '요청 결과를 확인할 수 없어요. 로그인 상태를 확인해 주세요.')
    } finally {
      setBusy(false)
    }
  }

  return <form className="withdrawal" onSubmit={submit}>
    <strong>탈퇴하면 자료를 복구할 수 없어요.</strong>
    <p>계정과 프로필, 소스와 첨부파일, 템플릿, 문서와 버전, 이미지와 참고자료, AI 생성 이력을 영구 삭제해요.</p>
    <p>모든 기기에서 로그아웃하고 소셜 연동과 로컬 AI 인증을 삭제해요. 외부 서비스 계정은 유지돼요.</p>
    {token ? <>
      <p>본인 확인을 마쳤어요. 5분 안에 최종 확인해 주세요.</p>
      <label><input type="checkbox" checked={agreed} disabled={busy}
        onChange={event => setAgreed(event.target.checked)} /> 계정과 모든 자료의 영구 삭제에 동의합니다.</label>
    </> : settings.passwordEnabled ? (
      <label>현재 비밀번호<input type="password" name="password" required autoComplete="current-password" /></label>
    ) : <>
      <p>연결한 계정으로 다시 인증해 주세요. 인증 화면으로 이동하면 저장하지 않은 편집 내용은 사라져요.</p>
      {!providers.length && <p role="alert">사용 가능한 인증 수단이 없어요. 제공자 설정을 확인해 주세요.</p>}
      {providers.map(({ provider }) => <button key={provider} type="button" disabled={busy}
        onClick={event => submit(event, provider)}>{providerNames[provider]}로 본인 확인</button>)}
    </>}
    {error && <p role="alert">{error}</p>}
    <div className="social-actions">
      <button type="button" className="button-muted" disabled={busy} onClick={onClose}>취소</button>
      {token ? <button type="submit" className="button-danger" disabled={busy || !agreed}>영구 삭제하고 탈퇴</button>
        : settings.passwordEnabled && <button type="submit" disabled={busy}>본인 확인</button>}
    </div>
  </form>
}

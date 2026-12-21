import { useEffect, useRef, useState } from 'react'
import { apiFetch, requestSessionCheck } from './apiFetch.js'
import { providerNames } from './socialRequests.js'
import './AccountMerge.css'

const resources = [
  ['sources', '소스'], ['templates', '템플릿'], ['guides', '가이드'], ['jobs', '생성 이력'],
]

export default function AccountMerge({ preview, email, onClose, onMerged }) {
  const dialog = useRef(null)
  const [busy, setBusy] = useState(false)
  const [agreed, setAgreed] = useState(false)
  const [error, setError] = useState('')
  const [expired, setExpired] = useState(false)
  const provider = providerNames[preview.provider]

  useEffect(() => {
    const element = dialog.current
    element.showModal()
    const timer = setTimeout(() => setExpired(true), Math.max(0, Date.parse(preview.expires_at) - Date.now()))
    return () => {
      clearTimeout(timer)
      element.close()
    }
  }, [preview])

  async function cancel() {
    if (busy) return
    setBusy(true)
    try {
      const response = await apiFetch('/api/auth/merge', { method: 'DELETE' })
      if (response.status === 401) requestSessionCheck()
    } catch {
      // The confirmation token is discarded with this dialog and expires on the server.
    } finally {
      onClose()
    }
  }

  async function submit(event) {
    event.preventDefault()
    if (busy || expired || !agreed) return
    const field = event.currentTarget.elements.password
    const password = field.value
    field.value = ''
    setBusy(true)
    setError('')
    try {
      const response = await apiFetch('/api/auth/merge', {
        method: 'POST', cache: 'no-store', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ merge_token: preview.merge_token, password, confirmation: 'MERGE' }),
      })
      if (response.status === 401) requestSessionCheck()
      const result = await response.json()
      if (!response.ok || result.error !== null) {
        setError(result.error_message || '계정 통합에 실패했어요. 연동을 다시 시작해 주세요.')
        return
      }
      onMerged(provider)
    } catch {
      setError('통합 결과를 확인할 수 없어요. 계정 연동에서 연결 상태를 확인해 주세요.')
    } finally {
      setBusy(false)
    }
  }

  return <dialog className="account-merge" ref={dialog} aria-labelledby="merge-title"
    onCancel={event => { event.preventDefault(); cancel() }}>
    <form onSubmit={submit}>
      <h2 id="merge-title">{provider} 계정을 통합할까요?</h2>
      <p>이미 {provider}로 가입한 계정이 있어요. 아래 자료와 로그인 수단을 현재 계정으로 옮깁니다.</p>
      <strong className="merge-owner">{email}</strong>
      <table>
        <thead><tr><th>자료</th><th>현재 계정</th><th>{provider}</th><th>통합 후</th></tr></thead>
        <tbody>{resources.map(([key, label]) => <tr key={key}>
          <th scope="row">{label}</th><td>{preview.current[key]}</td><td>{preview.incoming[key]}</td>
          <td>{preview.current[key] + preview.incoming[key]}</td>
        </tr>)}</tbody>
      </table>
      <p>기존 {provider} 전용 Catchup 계정은 삭제되고 모든 기기에서 로그아웃됩니다.
        해당 계정의 ChatGPT 연결은 해제되며 현재 계정의 프로필과 연결은 유지됩니다.</p>
      <label className="merge-password">현재 일반 계정 비밀번호
        <input type="password" name="password" autoComplete="current-password" required maxLength={128}
          disabled={busy || expired} />
      </label>
      <label className="merge-consent">
        <input type="checkbox" checked={agreed} disabled={busy || expired}
          onChange={event => setAgreed(event.target.checked)} />
        통합 후에는 계정을 다시 분리할 수 없음을 확인했어요.
      </label>
      {(error || expired) && <p role="alert">{expired ? '5분이 지났어요. 계정 연동을 다시 시작해 주세요.' : error}</p>}
      <div className="merge-actions">
        <button type="button" onClick={cancel} disabled={busy}>취소</button>
        <button type="submit" disabled={!agreed || busy || expired}>계정 통합하기</button>
      </div>
    </form>
  </dialog>
}

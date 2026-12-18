import { useEffect, useRef, useState } from 'react'
import { isAiConnectionPending, observeAiConnection } from './aiConnectionRequests.js'
import { SectionMessage } from './UiFeedback.jsx'
import './AiConnectionPanel.css'

const connectionLabels = {
  NOT_REGISTERED: '연결된 ChatGPT 계정이 없어요.',
  READY: '연결됨 · ChatGPT 플랜 사용 권한이 있어요.',
  REFRESH_REQUIRED: '연결됨 · 플랜을 사용하려면 연결을 갱신해야 해요.',
  PLAN_USAGE_DISABLED: '연결됨 · ChatGPT 플랜 사용 권한이 없어요.',
  SIGN_IN_REQUIRED: '연결을 사용하려면 ChatGPT에 다시 로그인해 주세요.',
  REVOCATION_UNCONFIRMED: '로컬 연결이 해제됐어요. ChatGPT에서 접근 권한 해제 여부를 확인해 주세요.',
  REVOKED: 'ChatGPT 연결이 해제됐어요.',
}

const operationLabels = {
  SIGNING_IN: '기본 브라우저에서 ChatGPT 연결을 승인하거나 취소해 주세요.',
  DISCONNECTING: 'ChatGPT 연결을 해제하고 있어요.',
  CANCELED: 'ChatGPT 연결 요청이 취소됐어요.',
  FAILED: '마지막 ChatGPT 연결 작업이 완료되지 않았어요.',
}

const disconnectedStatuses = new Set(['NOT_REGISTERED', 'REVOCATION_UNCONFIRMED', 'REVOKED'])
const requestErrors = {
  forbidden: '이 주소에서는 AI 연결을 관리할 수 없어요. 서버에서 허용한 로컬 주소와 포트로 접속해 주세요.',
  cancel: '인증 취소 결과를 확인하지 못했어요. 상태를 다시 확인해 주세요.',
  status: 'ChatGPT 연결 상태를 확인하지 못했어요.',
  connect: 'ChatGPT 연결을 시작하지 못했어요.',
  reauthenticate: 'ChatGPT 재인증을 시작하지 못했어요.',
  disconnect: 'ChatGPT 연결 해제 결과를 확인하지 못했어요.',
}

function useAiConnection() {
  const [view, setView] = useState({ status: null, action: 'status', error: null })
  const connection = useRef(null)

  useEffect(() => {
    const observer = observeAiConnection(setView)
    connection.current = observer
    return () => observer.stop()
  }, [])

  return { ...view, connection }
}

export function AiSettings({ onBack }) {
  return (
    <main className="career-library-content">
      <div className="career-library-heading">
        <h1 tabIndex={-1} autoFocus>AI 설정</h1>
        {onBack && <button type="button" onClick={onBack}>가이드 편집으로 돌아가기</button>}
      </div>
      <AiConnectionPanel />
    </main>
  )
}

export function GuideGenerationActions({ disabled, target, onOpenSettings }) {
  const { status, error } = useAiConnection()
  const pending = isAiConnectionPending(status)
  // 생성 접수 시 서버가 갱신 가능한 연결과 플랜 권한을 최종 확인한다.
  const unavailable = !error && (pending || (!status?.generationAvailable && status?.connectionStatus !== 'REFRESH_REQUIRED'))
  let message = null
  if (error) message = requestErrors[error]
  else if (pending) message = operationLabels[status.operationStatus]
  else if (disconnectedStatuses.has(status?.connectionStatus)) {
    message = '초안을 생성하려면 AI 설정에서 ChatGPT 계정을 연결해 주세요.'
  } else if (status && unavailable) message = connectionLabels[status.connectionStatus]


  return (
    <>
      {message && (
        <SectionMessage>
          {message}{' '}
          <button type="button" disabled={disabled} onClick={onOpenSettings}>AI 설정으로 이동</button>
        </SectionMessage>
      )}
      <button type="submit" value="ALL" disabled={disabled || unavailable}>전체 생성</button>
      <button type="submit" value="SELECTED" disabled={disabled || unavailable || !target}>선택 생성</button>
    </>
  )
}

function AiConnectionPanel() {
  const { status, action, error, connection } = useAiConnection()
  const [refreshState, setRefreshState] = useState('idle')
  const refreshing = refreshState === 'loading'

  useEffect(() => {
    if (refreshState !== 'success') return
    const timer = setTimeout(() => setRefreshState('idle'), 3000)
    return () => clearTimeout(timer)
  }, [refreshState])

  async function refreshConnectionStatus() {
    setRefreshState('loading')
    const result = await connection.current.run('status')
    setRefreshState(result ? 'success' : 'idle')
  }

  const pending = isAiConnectionPending(status)
  const disconnected = disconnectedStatuses.has(status?.connectionStatus)
  const showConnectionActions = status && !error
  const operationMessage = action === 'disconnect' ? operationLabels.DISCONNECTING
    : action === 'connect' || action === 'reauthenticate' ? 'ChatGPT 로그인 요청을 보내고 있어요.'
      : !error && operationLabels[status?.operationStatus]

  return (
    <section className="ai-connection-panel ui-panel" aria-labelledby="ai-connection-heading">
      <div role="status">
        <h2 id="ai-connection-heading">ChatGPT 연결</h2>
        <p>초안 생성에는 ChatGPT 플랜 사용량이 차감되며, 한도에 도달하면 생성이 제한될 수 있어요.</p>
        {status && !error && (
          <p className="ai-connection-state" data-ready={status.connectionStatus === 'READY'}>
            {connectionLabels[status.connectionStatus]}
          </p>
        )}
        {!status && !refreshing && action === 'status' && <p>연결 상태를 확인하고 있어요.</p>}
        {operationMessage && <p>{operationMessage}</p>}
      </div>
      {status?.signInId && !error && <SignInCountdown expiresAt={status.signInExpiresAt} />}
      {error && <SectionMessage kind="danger">{requestErrors[error]}</SectionMessage>}
      <div className="ai-connection-actions">
        {showConnectionActions && status.signInId && (
          <button type="button" disabled={Boolean(action)}
            onClick={() => connection.current.run('cancel', status.signInId)}>
            {action === 'cancel' ? '취소 중…' : '인증 취소'}
          </button>
        )}
        {showConnectionActions && (disconnected
          ? <button type="button" className="button-primary" disabled={Boolean(action) || pending} onClick={() => connection.current.run('connect')}>
            ChatGPT로 계속하기
          </button>
          : <>
            <button type="button" disabled={Boolean(action) || pending} onClick={() => connection.current.run('reauthenticate')}>
              재인증
            </button>
            <button type="button" className="button-danger-text" disabled={Boolean(action) || pending} onClick={() => connection.current.run('disconnect')}>
              연결 해제
            </button>
          </>)}
        {(refreshing || error || (status && !pending)) && (
          <button type="button" disabled={Boolean(action) || refreshing} aria-busy={refreshing} onClick={refreshConnectionStatus}>
            {refreshing ? '새로고침 중…' : '상태 새로고침'}
          </button>
        )}
        <a href="https://chatgpt.com/settings/usage" target="_blank" rel="noreferrer">사용량 관리</a>
      </div>
      {refreshState === 'success' && !error && !action && (
        <SectionMessage kind="success">연결 상태를 새로고침했어요.</SectionMessage>
      )}
    </section>
  )
}

function SignInCountdown({ expiresAt }) {
  const [now, setNow] = useState(Date.now)
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 1000)
    return () => clearInterval(timer)
  }, [])

  const seconds = Math.max(0, Math.ceil((expiresAt - now) / 1000))
  return (
    <p role="timer">
      {seconds > 0
        ? `인증 대기 시간 ${Math.floor(seconds / 60)}분 ${String(seconds % 60).padStart(2, '0')}초 남음`
        : '인증 결과를 확인하고 있어요.'}
    </p>
  )
}

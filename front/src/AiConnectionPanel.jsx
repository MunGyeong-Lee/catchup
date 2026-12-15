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
  FAILED: 'ChatGPT 연결 작업에 실패했어요.',
}

const disconnectedStatuses = new Set(['NOT_REGISTERED', 'REVOCATION_UNCONFIRMED', 'REVOKED'])
const requestErrors = {
  status: 'ChatGPT 연결 상태를 확인하지 못했어요.',
  connect: 'ChatGPT 연결을 시작하지 못했어요.',
  reauthenticate: 'ChatGPT 재인증을 시작하지 못했어요.',
  disconnect: 'ChatGPT 연결 해제 결과를 확인하지 못했어요.',
}

export default function AiConnectionPanel() {
  const [view, setView] = useState({ status: null, action: 'status', error: null })
  const connection = useRef(null)

  useEffect(() => {
    const observer = observeAiConnection(setView)
    connection.current = observer
    return () => observer.stop()
  }, [])

  const { status, action, error } = view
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
        {!status && action === 'status' && <p>연결 상태를 확인하고 있어요.</p>}
        {operationMessage && <p>{operationMessage}</p>}
      </div>
      {error && <SectionMessage kind="danger">{requestErrors[error]}</SectionMessage>}
      <div className="ai-connection-actions">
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
        {(error || (status && !pending)) && (
          <button type="button" disabled={Boolean(action)} onClick={() => connection.current.run('status')}>
            상태 확인
          </button>
        )}
        <a href="https://chatgpt.com/settings/usage" target="_blank" rel="noreferrer">사용량 관리</a>
      </div>
    </section>
  )
}

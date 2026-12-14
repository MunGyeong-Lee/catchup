import './GenerationStatusPanel.css'
import { SectionMessage } from './UiFeedback.jsx'

// job is the response field of a successful generation job lookup.
export default function GenerationStatusPanel({ job }) {
  switch (job?.status) {
    case 'QUEUED':
      return <SectionMessage>초안 생성을 기다리고 있어요.</SectionMessage>
    case 'RUNNING':
      return <SectionMessage>초안을 생성하고 있어요.</SectionMessage>
    case 'FAILED':
      return <SectionMessage kind="danger">{job.failure.message}</SectionMessage>
    case 'SUCCEEDED':
      break
    default:
      return null
  }

  const { application_status: applicationStatus, drafts } = job.result
  if (applicationStatus === 'APPLIED') {
    return <SectionMessage kind="success">생성한 초안을 가이드에 반영했어요.</SectionMessage>
  }

  if (applicationStatus !== 'EDIT_CONFLICT') return null

  return (
    <div>
      <SectionMessage kind="warning">생성 중 편집 내용이 바뀌어 현재 편집 내용을 유지했어요. 생성한 초안을 확인할 수 있어요.</SectionMessage>
      <ul className="generation-drafts" aria-label="생성 초안">
        {drafts.map(({ target, content }) => {
          const { page_number: pageNumber, block_id: blockId, paragraph_id: paragraphId } = target
          const targetType = blockId === undefined ? '문단' : '블록'
          const targetId = blockId ?? paragraphId
          return (
            <li key={`${pageNumber}-${targetType}-${targetId}`}>
              <strong>{pageNumber}페이지 {targetType} {targetId}</strong>
              <p>{content}</p>
            </li>
          )
        })}
      </ul>
    </div>
  )
}

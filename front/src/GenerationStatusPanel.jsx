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
  const applied = applicationStatus === 'APPLIED'
  const allOmitted = applicationStatus === 'OMITTED'
  if (!applied && !allOmitted && applicationStatus !== 'EDIT_CONFLICT') return null

  return (
    <div>
      {applied || allOmitted ? (
        <SectionMessage kind={allOmitted ? 'warning' : 'success'}>
          {allOmitted ? '근거가 부족해 초안을 반영하지 않았어요. 기존 내용을 유지했어요.' : '생성한 초안을 가이드에 반영했어요.'}
        </SectionMessage>
      ) : (
        <SectionMessage kind="warning">생성 중 편집 내용이 바뀌어 현재 편집 내용을 유지했어요. 생성한 초안을 확인할 수 있어요.</SectionMessage>
      )}
      <ul className="generation-drafts" aria-label="생성 초안">
        {drafts.map(({ target, content, source_ids: sourceIds, source_facts: facts, omitted }) => {
          const { page_number: pageNumber, block_id: blockId, paragraph_id: paragraphId } = target
          const targetType = blockId === undefined ? '문단' : '블록'
          const targetId = blockId ?? paragraphId
          return (
            <li key={`${pageNumber}-${targetType}-${targetId}`}>
              <strong>{pageNumber}페이지 {targetType} {targetId}</strong>
              {content && <p>{content}</p>}
              {sourceIds?.map(id => (
                <details key={id}>
                  <summary>사용한 소스 #{id}</summary>
                  <p>{facts?.[id]}</p>
                </details>
              ))}
              {sourceIds === undefined && applied && <p>이전 작업에는 출처 기록이 없어요.</p>}
              {omitted && <p role="status">근거가 부족한 항목은 생략했어요. 이력·경험·자격증 중 추가할 소스가 있나요?</p>}
            </li>
          )
        })}
      </ul>
    </div>
  )
}

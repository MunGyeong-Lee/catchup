import SourceClarification from './SourceClarification.jsx'
import './GenerationStatusPanel.css'
import { SectionMessage } from './UiFeedback.jsx'

function QualityReport({ quality }) {
  if (!quality?.length) return null
  const attempts = quality.reduce((sum, item) => sum + item.attempts, 0)
  return <section aria-label="생성 품질 검사">
    <h3>생성 품질 검사</h3>
    {quality.map(({ target, detected, remaining, attempts: count }) => {
      const position = target.block_id == null ? '문단 ' + target.paragraph_id : '블록 ' + target.block_id
      return <div key={target.page_number + position}>
        <strong>{target.page_number}페이지 {position} · 추가 요청 {count}회</strong>
        {detected.filter(reason => !remaining.includes(reason)).map(reason => <p key={reason}>{reason}</p>)}
        {remaining.length ? <SectionMessage kind="warning">
          {attempts >= 2 && '자동 보정 2회 한도에 도달했어요. '}
          남은 문제 — {remaining.join(' ')} 해당 위치의 원본을 유지했어요.
          소스와 분량, 서식을 확인한 뒤 직접 편집하거나 해당 위치만 다시 생성해 주세요.
        </SectionMessage> : <p>보정 후 검사를 통과했어요.</p>}
      </div>
    })}
  </section>
}

// job is the response field of a successful generation job lookup.
export default function GenerationStatusPanel({ job, jobs }) {
  switch (job?.status) {
    case 'QUEUED':
      return <SectionMessage>초안 생성을 기다리고 있어요.</SectionMessage>
    case 'RUNNING':
      return <SectionMessage>초안을 생성하고 있어요.</SectionMessage>
    case 'FAILED':
      return <>
        <SectionMessage kind="danger">{job.failure.message} 원본을 유지했어요. 직접 편집하거나 상태를 확인한 뒤 다시 요청해 주세요.</SectionMessage>
        <QualityReport quality={job.quality} />
      </>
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
      <QualityReport quality={job.quality} />
      <ul className="generation-drafts" aria-label="생성 초안">
        {drafts.map(({ target, content, source_ids: sourceIds, source_facts: facts, omitted, questions }) => {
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
              {questions?.map(question => <SourceClarification key={question.sourceId}
                jobs={jobs} job={job} target={target} content={content} question={question} />)}
            </li>
          )
        })}
      </ul>
    </div>
  )
}

import { useListPage } from './workspaceNavigation.js'
import { useEffect, useRef, useState } from 'react'
import { fetchGenerationJobs, fetchGenerationJobStatus, describeJob, mergeJob } from './generationJobRequests.js'
import GenerationStatusPanel from './GenerationStatusPanel.jsx'
import ListPagination from './ListPagination.jsx'
import { PageState } from './UiFeedback.jsx'
import { formatSourceCreatedAt } from './sourceDates.js'
import './GenerationJobList.css'

function GenerationDraft({ jobs, jobId, conflict, failed, onClose, onReview }) {
  const title = failed ? '실패 사유 확인' : conflict ? '반영되지 않은 초안' : '생성 근거 확인'
  const dialog = useRef(null)
  const [result, setResult] = useState(null)
  useEffect(() => {
    const element = dialog.current
    const controller = new AbortController()
    element.showModal()
    fetchGenerationJobStatus(jobId, controller.signal).then(job => {
      if (!controller.signal.aborted) setResult({ job })
    }).catch(() => {
      if (!controller.signal.aborted) setResult({ failed: true })
    })
    return () => {
      controller.abort()
      element.close()
    }
  }, [jobId])
  return <dialog className="conflict-draft" aria-label={title} ref={dialog}
    onCancel={event => { event.preventDefault(); onClose() }}>
    <h2>{title}</h2>
    {!result && <p role="status">초안을 불러오고 있어요.</p>}
    {result?.failed && <p role="alert">초안을 불러오지 못했어요. 다시 시도해 주세요.</p>}
    {result?.job && <GenerationStatusPanel jobs={jobs} job={result.job} />}
    {onReview && result?.job?.result?.drafts.some(draft => draft.omitted) && (
      <button type="button" onClick={onReview}>가이드에서 소재 확인</button>
    )}
    <button type="button" onClick={onClose}>닫기</button>
  </dialog>
}

export default function GenerationJobList({ feed, onOpenGuide, timeZone }) {
  const [pageNumber, setPageNumber] = useListPage('jobs')
  const [result, setResult] = useState(null)
  const [attempt, setAttempt] = useState(0)
  const [draft, setDraft] = useState(null)
  const [connected, setConnected] = useState(feed.isConnected)

  useEffect(() => {
    const controller = new AbortController()
    const { signal } = controller
    const buffered = []
    let loading = true
    const unsubscribe = feed.subscribe({
      connection: setConnected,
      job(job) {
        if (loading) buffered.push(job)
        else setResult(previous => previous?.page ? { page: mergeJob(previous.page, job) } : previous)
      },
    })
    fetchGenerationJobs(pageNumber, signal).then(page => {
      if (signal.aborted) return
      loading = false
      feed.reconcilePage(page)
      setResult({ page: buffered.reduce(mergeJob, page) })
    }).catch(() => {
      if (!signal.aborted) setResult({ failed: true })
    })
    return () => {
      controller.abort()
      unsubscribe()
    }
  }, [feed, pageNumber, attempt])

  const page = result?.page
  return <main className="career-library-content generation-jobs">
    <div className="career-library-heading">
      <h1>AI 생성 작업</h1>
      <span className="generation-live" data-connected={connected}>{connected ? '실시간 연결됨' : '실시간 연결 대기 중'}</span>
    </div>
    {!result && <PageState kind="loading" title="생성 작업을 불러오고 있어요." />}
    {result?.failed && <PageState kind="error" title="생성 작업을 불러오지 못했어요.">
      <button type="button" onClick={() => { setResult(null); setAttempt(value => value + 1) }}>목록 다시 불러오기</button>
    </PageState>}
    {page?.items.length === 0 && <PageState title="접수된 생성 작업이 없어요." />}
    {page?.items.length > 0 && <div className="generation-table">
      <table aria-label="AI 생성 작업 목록">
        <thead><tr><th>가이드명</th><th>요청 시각</th><th>상태</th><th>상세</th></tr></thead>
        <tbody>{page.items.map(job => {
          const { label, reason } = describeJob(job)
          return <tr key={job.job_id} data-job-id={job.job_id}>
            <th scope="row">
              {job.guid_id == null ? <>{job.guid_title || '삭제된 가이드'} <small>삭제됨</small></>
                : <button type="button" onClick={event => onOpenGuide(job.guid_id, event.currentTarget)}>{job.guid_title}</button>}
            </th>
            <td><time dateTime={job.created_at}>{formatSourceCreatedAt(job.created_at, timeZone)}</time></td>
            <td><span className="generation-status" data-status={label}>{label}</span></td>
            <td>{reason}
              {['SUCCEEDED', 'FAILED'].includes(job.status) && <button type="button" onClick={event => setDraft({ ...job, trigger: event.currentTarget })}>
                {job.status === 'FAILED' ? '실패 사유 확인' : job.application_status === 'EDIT_CONFLICT' ? '초안 보기' : '생성 근거 확인'}
              </button>}
            </td>
          </tr>
        })}</tbody>
      </table>
    </div>}
    {page?.totalPages > 1 && <ListPagination label="AI 생성 작업 페이지" pageNumber={pageNumber} totalPages={page.totalPages}
      onChange={next => { setResult(null); setPageNumber(next) }} />}
    {draft && <GenerationDraft jobs={page?.items} jobId={draft.job_id} failed={draft.status === 'FAILED'} conflict={draft.application_status === 'EDIT_CONFLICT'}
      onReview={draft.guid_id == null ? null : () => {
        setDraft(null)
        onOpenGuide(draft.guid_id, draft.trigger)
      }}
      onClose={() => setDraft(null)} />}
  </main>
}

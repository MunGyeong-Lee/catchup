import { useState } from 'react'
import { describeJob } from './generationJobRequests.js'
import { apiFetch } from './apiFetch.js'

const labels = {
  startMonth: '언제 시작했나요?',
  endMonth: '언제 끝났나요?',
  contribution: '직접 맡은 일은 무엇인가요?',
  outcome: '어떤 성과가 있었나요? 확인할 수 있는 근거도 적어 주세요.',
  technologies: '직접 사용한 기술은 무엇인가요?',
  role: '어떤 역할을 맡았나요?',
  description: '직접 기여한 일과 결과는 무엇인가요?',
  issuer: '어디에서 발급했나요?',
}

export default function SourceClarification({ jobs, job, target, content, question }) {
  const { name, sourceId, fields } = question
  const [values, setValues] = useState({})
  const [consent, setConsent] = useState({})
  const [status, setStatus] = useState('')
  const [receipt, setReceipt] = useState(null)
  const accepted = jobs?.find(item => item.job_id === receipt?.id)
  const failed = accepted?.status === 'FAILED'
  const [error, setError] = useState('')
  const answers = fields.filter(field => values[field]?.trim())
    .map(field => ({ field, value: values[field].trim(), save: consent[field] === true }))
  const saving = answers.some(answer => answer.save)

  async function submit(event) {
    event.preventDefault()
    if (!answers.length || status === 'sending' || (failed && receipt.saved)) return
    setReceipt(null)
    setStatus('sending')
    setError('')
    try {
      const response = await apiFetch(`/api/documents/${job.document_id}/generation-jobs`, {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          scope: 'SELECTED', targets: [target], regeneration_mode: content ? 'BODY' : undefined,
          clarification: { job_id: job.job_id, sourceId, answers },
        }),
      })
      const payload = await response.json()
      if (!response.ok || !payload.response?.job_id) {
        setError(payload.error_message || '기간과 입력 내용을 확인해 주세요.')
        setStatus('')
        return
      }
      setReceipt({ id: payload.response.job_id, saved: saving })
      setStatus('accepted')
    } catch {
      setError('접수 여부를 확인할 수 없어요. 다시 요청하기 전에 작업 목록을 확인해 주세요.')
      setStatus('')
    }
  }

  if (status === 'skip') return null
  if (status === 'accepted' && !failed) return <p role="status">
    {saving && '동의한 항목을 원본에 저장했어요. '}새 작업을 접수했어요. 목록에서 결과를 확인해 주세요.
  </p>
  return <form className="source-clarification" onSubmit={submit}>
    <fieldset disabled={status === 'sending'}>
      <legend>{name} #{sourceId} · 부족한 정보 보완 (선택)</legend>
      <p>확인할 수 있는 사실만 적어 주세요. 기본적으로 이번 생성에만 사용해요.</p>
      {fields.map(field => <label key={field}>{labels[field]}
        <input type={field.endsWith('Month') ? 'month' : 'text'} maxLength={2000}
          value={values[field] ?? ''} onChange={event => {
            setValues({ ...values, [field]: event.target.value })
            setConsent({ ...consent, [field]: false })
          }} />
      </label>)}
      {answers.length > 0 && <>
        <strong>원본 변경 확인 · {name} #{sourceId}</strong>
        <p>선택한 항목은 작업 접수 시 저장돼요. 생성에 실패해도 저장한 값은 유지돼요.</p>
        {answers.map(({ field, value, save }) => <label key={field}>
          <input type="checkbox" checked={save}
            onChange={event => setConsent({ ...consent, [field]: event.target.checked })} />
          {labels[field]} 입력 없음 → {value} · 원본에 저장
        </label>)}
      </>}
      {failed && <p role="alert">{describeJob(accepted).reason} 답변은 직접 수정할 수 있어요.
        {receipt.saved && ' 선택한 항목은 이미 저장됐어요. 현재 소스로 다시 생성해 주세요.'}
      </p>}
      {error && <p role="alert">{error} 직접 편집하거나 확인 후 다시 요청해 주세요.</p>}
      <div>
        <button type="button" onClick={() => setStatus('skip')}>건너뛰기</button>
        <button disabled={!answers.length || (failed && receipt.saved)}>{saving ? '선택 항목 저장 후 생성' : '이번에만 사용해 생성'}</button>
      </div>
    </fieldset>
  </form>
}

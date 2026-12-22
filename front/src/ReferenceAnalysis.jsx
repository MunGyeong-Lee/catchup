import { useEffect, useState } from 'react'
import { fields, messages, requestAnalysis } from './referenceAnalysisRequests.js'

function Values({ values }) {
  return <dl className="career-detail-fields">
    {Object.entries(fields).map(([key, label]) => (
      <div key={key}><dt>{label}</dt><dd>{values[key] || '—'}</dd></div>
    ))}
  </dl>
}

export default function ReferenceAnalysis({ sourceId }) {
  const path = `/api/sources/${sourceId}/analysis`
  const [analysis, setAnalysis] = useState(null)
  const [draft, setDraft] = useState(null)
  const [busy, setBusy] = useState(false)
  const [failed, setFailed] = useState(false)
  const running = analysis?.status === 'RUNNING'

  useEffect(() => {
    if (busy || failed || (analysis && !running)) return
    const controller = new AbortController()
    const timer = setTimeout(async () => {
      try {
        const next = await requestAnalysis(path, { signal: controller.signal })
        if (!controller.signal.aborted) setAnalysis(next)
      } catch {
        if (!controller.signal.aborted) setFailed(true)
      }
    }, running ? 1500 : 0)
    return () => { clearTimeout(timer); controller.abort() }
  }, [analysis, busy, failed, path, running])

  async function send(action, options) {
    setBusy(true)
    try {
      setAnalysis(await requestAnalysis(path + action, options))
      setDraft(null)
      setFailed(false)
    } catch {
      setFailed(true)
    } finally {
      setBusy(false)
    }
  }

  return (
    <section className="reference-analysis" aria-label="레퍼런스 분석">
      <h2>레퍼런스 분석</h2>
      {failed && <div role="alert">요청을 처리하지 못했어요. <button type="button" disabled={busy}
        onClick={() => { setFailed(false); setAnalysis(null) }}>상태 다시 확인</button></div>}
      <p role="status">{analysis ? messages[analysis.status] : !failed && '분석 상태를 확인하고 있어요.'}</p>
      {analysis && <>
        {analysis.edited && <strong>내 편집본 사용 중</strong>}
        {draft ? <>
          {Object.entries(fields).map(([key, label]) => (
            <label key={key}>{label}
              <textarea rows={2} maxLength={1000} disabled={busy} value={draft[key]}
                onChange={event => setDraft({ ...draft, [key]: event.target.value })} />
            </label>
          ))}
          <div>
            <button type="button" disabled={busy} onClick={() => send('', {
              method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(draft),
            })}>편집본 저장</button>
            <button type="button" disabled={busy} onClick={() => setDraft(null)}>취소</button>
          </div>
        </> : <>
          {analysis.current && <Values values={analysis.current} />}
          <div>
            <button type="button" disabled={busy} onClick={() => setDraft(
              Object.fromEntries(Object.keys(fields).map(key => [key, analysis.current?.[key] ?? ''])),
            )}>직접 편집</button>
            <button type="button" disabled={busy || running} onClick={() => send('/retry', { method: 'POST' })}>
              {analysis.status === 'READY' ? '재분석' : analysis.status === 'IDLE' ? '분석 시작' : '분석 다시 시도'}
            </button>
          </div>
          {analysis.candidate && <>
            <h3>AI 분석 결과</h3>
            <Values values={analysis.candidate} />
            <button type="button" disabled={busy}
              onClick={() => send('/apply?job=' + analysis.job, { method: 'POST' })}>편집본 대신 AI 결과 적용</button>
          </>}
        </>}
      </>}
    </section>
  )
}

import { useState } from 'react'
import { apiFetch } from './apiFetch.js'
import { templateDocumentTypes } from './templateDraft.js'

export default function ReferenceSuggestion({ global, snapshot, fixedType, onRequest, onApply }) {
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')
  const [result, setResult] = useState(null)

  async function suggest() {
    if (pending) return
    onRequest()
    setPending(true)
    setError('')
    setResult(null)
    try {
      const response = await apiFetch('/api/templates/suggestions', {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ references: global.references, rules: global.rules, document_type: fixedType }),
      })
      const body = await response.json()
      if (!response.ok || body.error) {
        setError(body.field_errors?.references || (response.status === 502
          ? '안전한 템플릿을 만들지 못했어요.' : body.error_message || '설계를 요청하지 못했어요.'))
        return
      }
      setResult({ snapshot, proposal: body.response })
    } catch {
      setError('설계를 요청하지 못했어요.')
    } finally {
      setPending(false)
    }
  }

  const proposal = result?.proposal
  return <section className="writing-scopes" aria-label="레퍼런스 자동 설계">
    <p>전체 범위에서 레퍼런스를 선택하면 분석 결과로 빈 페이지와 작성 규칙을 제안해요.
      {fixedType && ' 선택한 문서 유형을 유지해요.'}</p>
    <button type="button" disabled={pending || !global?.references?.length} onClick={suggest}>
      {pending ? '설계 중…' : error ? '설계 다시 시도' : '레퍼런스로 설계'}
    </button>
    {error && <p role="alert">{error} 직접 편집하거나 다시 시도해 주세요.</p>}
    {proposal && (snapshot !== result.snapshot
      ? <p role="status">편집 내용이 바뀌어 제안을 적용하지 않았어요. 필요하면 다시 설계해 주세요.</p>
      : <>
        <p>추천 유형 · {proposal.candidates.map(type => templateDocumentTypes[type]).join(' / ')}</p>
        <p>{proposal.global.rules} · {proposal.global.tone}</p>
        <ol>{proposal.structure.pages.map((page, index) => <li key={index}>
          {page.orientation === 'LANDSCAPE' ? '가로' : '세로'} · {page.blocks.map(block => block.title).join(' / ')}
        </li>)}</ol>
        <button type="button" onClick={() => {
          onApply(proposal)
          setResult(null)
        }}>현재 배치를 제안으로 교체</button>
      </>)}
  </section>
}

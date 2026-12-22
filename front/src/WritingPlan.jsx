import { useEffect, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { useUnsavedChanges } from './workspaceNavigation.js'
import { planWarning, requestWritingPlan } from './writingPlan.js'
import './WritingPlan.css'

const labels = { direction: '작성 방향', tone: '문체', length: '분량', missing: '부족한 정보' }

function PlanDialog({ initialPlan, documentId, updatedAt, onClose, onSaved }) {
  const dialog = useRef(null)
  const pending = useRef(null)
  const [plan, setPlan] = useState(null)
  const [proposal, setProposal] = useState(null)
  const [dirty, setDirty] = useState(Boolean(initialPlan?.sections && initialPlan.updatedAt === updatedAt))
  const [saving, setSaving] = useState(false)
  const [generating, setGenerating] = useState(false)
  const [error, setError] = useState(initialPlan?.error ?? '')
  useUnsavedChanges(dirty)

  useEffect(() => {
    const modal = dialog.current
    modal.showModal()
    const controller = new AbortController()
    requestWritingPlan(documentId, 'GET', null, controller.signal).then(result => {
      if (result.updatedAt !== updatedAt) throw new Error('문서가 변경됐어요. 다시 열어 주세요.')
      if (initialPlan?.sections && initialPlan.updatedAt !== updatedAt) {
        setError('문서가 변경되어 최신 계획을 열었어요. 내용을 확인해 주세요.')
      }
      setPlan(initialPlan?.updatedAt === updatedAt ? initialPlan : result)
    }).catch(reason => { if (!controller.signal.aborted) setError(reason.message) })
    return () => {
      controller.abort()
      pending.current?.abort()
      modal.close()
    }
  }, [documentId, updatedAt, initialPlan])

  function close() {
    if (!saving && (!dirty || window.confirm('저장하지 않은 계획을 버릴까요?'))) onClose()
  }

  function edit(next) {
    pending.current?.abort()
    setGenerating(false)
    setProposal(null)
    setDirty(true)
    setPlan(next)
  }

  async function suggest() {
    const controller = new AbortController()
    pending.current = controller
    setGenerating(true)
    setProposal(null)
    setError('')
    try {
      const result = await requestWritingPlan(documentId, 'POST', null, controller.signal)
      if (controller.signal.aborted) return
      if (result.updatedAt !== plan.updatedAt) throw new Error('문서가 변경됐어요. 다시 열어 주세요.')
      setProposal(result)
    } catch (reason) {
      if (!controller.signal.aborted) setError(reason.message)
    } finally {
      if (!controller.signal.aborted) setGenerating(false)
    }
  }

  async function save() {
    setSaving(true)
    setError('')
    pending.current?.abort()
    setGenerating(false)
    try {
      await requestWritingPlan(documentId, 'PUT', plan)
      await onSaved()
      onClose()
    } catch (reason) {
      setError(reason.message)
      setSaving(false)
    }
  }

  const available = plan && Object.keys(plan.positions).length > 0
  return createPortal(<dialog className="writing-plan" ref={dialog} aria-label="문서 작성 계획"
    onCancel={event => { event.preventDefault(); close() }}>
    <header><h2>문서 작성 계획</h2><button type="button" disabled={saving} onClick={close}>닫기</button></header>
    <p>AI 작성 위치의 소재와 흐름을 정해요. 본문과 디자인은 그대로 유지돼요.</p>
    {error && <p role="alert">{error}</p>}
    {plan && !available && <p>AI 작성이 설정된 위치가 없어요.</p>}
    {available && <fieldset disabled={saving}>
      <p>체크한 소재만 본문에 사용해요. 추천을 제외하려면 체크를 해제하고 다른 후보를 선택하세요.</p>
      <button type="button" disabled={generating} onClick={suggest}>
        {generating ? '계획 생성 중…' : error ? '계획 다시 시도' : 'AI 계획 제안'}
      </button>
      {generating && <small> 편집하면 요청을 취소해요.</small>}
      {proposal && <aside>
        <h3>AI 제안 · {proposal.flow}</h3>
        {Object.entries(proposal.positions).map(([key, position]) => {
          const section = proposal.sections[key]
          return <p key={key}><strong>{key} {position.title}</strong> · {section.sourceIds.map(id => position.sources[id]).join(', ')}
            {' · '}{Object.keys(labels).map(field => section[field]).filter(Boolean).join(' · ')}</p>
        })}
        <button type="button" onClick={() => edit(proposal)}>현재 계획을 제안으로 교체</button>
        <button type="button" onClick={() => setProposal(null)}>제안 닫기</button>
      </aside>}
      <label>전체 흐름<input maxLength={500} value={plan.flow} onChange={event => edit({ ...plan, flow: event.target.value })} /></label>
      {Object.entries(plan.positions).map(([key, position]) => {
        const section = plan.sections[key]
        const patch = change => edit({ ...plan, sections: { ...plan.sections, [key]: { ...section, ...change } } })
        const warning = planWarning(plan.sections, key, plan.positions)
        const [page, target] = key.split(':')
        return <section key={key}>
          <h3>{page}쪽 · {target.startsWith('b') ? '블록' : '문단'} {target.slice(1)} · {position.title}</h3>
          {Object.entries(position.sources).map(([id, name]) => <label key={id} className="plan-source">
            <input type="checkbox" aria-label={name} checked={section.sourceIds.includes(Number(id))}
              onChange={event => patch({ sourceIds: event.target.checked
                ? [...section.sourceIds, Number(id)] : section.sourceIds.filter(value => value !== Number(id)) })} />
            <span>{name}{position.reasons?.[id] && <small> · {position.reasons[id]}</small>}</span>
          </label>)}
          {warning && <p role="status">{warning}</p>}
          {Object.entries(labels).map(([field, label]) => <label key={field}>{label}
            <input maxLength={300} value={section[field]} onChange={event => patch({ [field]: event.target.value })} />
          </label>)}
        </section>
      })}
    </fieldset>}
    {available && <footer><button type="button" disabled={!dirty || saving} onClick={save}>계획 저장</button></footer>}
  </dialog>, document.body)
}

export default function WritingPlan({ disabled, onReviewClosed, ...props }) {
  const [open, setOpen] = useState(Boolean(props.initialPlan))
  return <div className="plan-entry">
    <button type="button" disabled={disabled} onClick={() => setOpen(true)}>문서 작성 계획</button>
    {disabled && <small> 변경 내용을 저장한 후 계획을 열 수 있어요.</small>}
    {open && <PlanDialog {...props} onClose={() => { setOpen(false); onReviewClosed?.() }} />}
  </div>
}

import GenerationLayoutOptions from './GenerationLayoutOptions.jsx'
import { useEffect, useRef, useState } from 'react'
import { regenerationModes, regenerationRequest } from './regeneration.js'
import './RegenerationDialog.css'

const guidance = {
  BODY: '잠금을 해제한 본문만 다시 씁니다. 디자인은 유지하며, 바뀐 문구의 개별 강조는 초기화됩니다.',
  DESIGN: '잠금을 해제한 블록의 디자인만 바꿉니다. 모든 본문과 수치는 그대로 유지됩니다.',
  BLOCKS: '잠금을 해제한 블록의 본문과 디자인을 함께 바꿉니다. 허용한 경우에만 잘리는 블록의 배치를 조정합니다.',
  ALL: '모든 블록의 잠금을 직접 해제해야 합니다. 직접 수정한 본문과 디자인이 모두 초기화될 수 있습니다. 일부 내용을 유지하려면 다른 재생성 범위를 선택하세요. 재생성 전 상태는 버전 이력에서 복원할 수 있습니다.',
}

export default function RegenerationDialog({ documentCopy, options, submitting, error, missingBrief, onCancel, onConfirm, onClearError }) {
  const dialog = useRef(null)
  const [mode, setMode] = useState('BODY')
  const [layoutOptions, setLayoutOptions] = useState({})
  const [instructions, setInstructions] = useState('')
  const [keys, setKeys] = useState([])
  const all = mode === 'ALL'
  const choices = mode === 'BODY' ? options.body : options.blocks
  const unlocked = choices.filter(item => keys.includes(item.key))
  const briefRequired = all && missingBrief
  const planRequired = !all && options.missingPlan
  const blocked = (all && unlocked.length !== choices.length) || !unlocked.length || briefRequired || planRequired
  useEffect(() => {
    const node = dialog.current
    node.showModal()
    return () => node.close()
  }, [])

  function submit(event) {
    event.preventDefault()
    if (submitting || blocked) return
    onConfirm({ ...regenerationRequest(mode, unlocked, instructions), ...layoutOptions })
  }

  return (
    <dialog className="regeneration" ref={dialog} aria-labelledby="regeneration-title"
      onCancel={event => { event.preventDefault(); if (!submitting) onCancel() }}>
      <form onSubmit={submit} onChange={error ? onClearError : undefined}>
        <h2 id="regeneration-title">AI 재생성</h2>
        <fieldset disabled={submitting}>
          <legend>재생성 범위</legend>
          <div className="regeneration-modes">
            {Object.entries(regenerationModes).map(([code, label]) => (options.blocks.length > 0 || code === 'BODY') &&
              <label key={code}>
                <input type="radio" name="regeneration-mode" value={code} checked={mode === code}
                  onChange={() => { setMode(code); setKeys([]); setLayoutOptions({}) }} />
                {label}
              </label>)}
          </div>
          <p className={all ? 'regeneration-warning' : ''} role={all ? 'alert' : undefined}>
            {documentCopy && mode === 'BODY' ? '잠금을 해제한 본문만 다시 쓰고 기존 서식 구간을 유지합니다.' : guidance[mode]}
          </p>
          <div className="regeneration-tools">
            <strong>잠금 해제 {unlocked.length} / {choices.length}</strong>
            <button type="button" disabled={unlocked.length === choices.length}
              onClick={() => setKeys(choices.map(item => item.key))}>모두 잠금 해제</button>
            <button type="button" disabled={!unlocked.length} onClick={() => setKeys([])}>모두 잠금</button>
          </div>
          <div className="regeneration-targets" role="group" aria-label="재생성 대상">
            {choices.map(({ key, label }) => {
              const checked = keys.includes(key)
              return <label className="regeneration-target" key={key}>
                <input type="checkbox" aria-label={label + ' 잠금 해제'} checked={checked}
                  onChange={() => setKeys(checked ? keys.filter(item => item !== key) : [...keys, key])} />
                <span>{label}</span>
                <small>{checked ? '잠금 해제' : '잠금'}</small>
              </label>
            })}
            {!choices.length && <p>이 범위에 다시 작성할 본문이 없습니다.</p>}
          </div>
          {mode !== 'BODY' && <GenerationLayoutOptions value={layoutOptions} onChange={setLayoutOptions} />}
          <label className="field">추가 요청사항
            <textarea rows={3} value={instructions} maxLength={2000} placeholder="원하는 변경 사항을 입력하세요. (선택)"
              onChange={event => setInstructions(event.target.value)} />
          </label>
          {briefRequired && <p role="alert">전체 재생성에는 문서 디자인 요청사항 또는 레퍼런스 파일이 필요해요.</p>}
          {planRequired && <p role="alert">저장된 공통 디자인이나 분석 결과가 없어 전체 재생성만 가능해요.</p>}
          {error && <p role="alert">{error}</p>}
          <div className="regeneration-actions">
            <button type="button" onClick={onCancel}>취소</button>
            <button type="submit" className="button-primary" disabled={blocked}>
              {submitting ? '요청 중…' : '재생성 시작'}
            </button>
          </div>
        </fieldset>
      </form>
    </dialog>
  )
}

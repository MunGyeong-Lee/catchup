import { apiFetch } from './apiFetch.js'
import { useEffect, useState } from 'react'
import { NumberField } from './FreeformSettings.jsx'
import { capacityRequest, capacityStatus, currentCharacterCount, updateArea, writingAreas } from './writingAreas.js'
import './WritingSettings.css'

function useCapacity(block, commonStyle) {
  const request = capacityRequest(block, commonStyle)
  const [measurement, setMeasurement] = useState(null)
  useEffect(() => {
    const controller = new AbortController()
    const timer = setTimeout(async () => {
      try {
        const response = await apiFetch('/api/templates/block-capacity', {
          method: 'POST', headers: { 'Content-Type': 'application/json' }, body: request, signal: controller.signal,
        })
        const data = await response.json()
        if (!response.ok || !data.response) throw new Error()
        if (!controller.signal.aborted) setMeasurement({ request, result: data.response })
      } catch {
        if (!controller.signal.aborted) setMeasurement({ request, failed: true })
      }
    }, 500)
    return () => {
      clearTimeout(timer)
      controller.abort()
    }
  }, [request])
  return measurement?.request === request ? measurement : { result: measurement?.result && {
    recommended: measurement.result.recommended, areas: measurement.result.areas,
  } }
}

function AreaSettings({ area, guide, onChange, body, recommended }) {
  const style = area.style ?? {}
  const changeStyle = values => onChange({ style: { ...style, ...values } })
  return <details className="writing-area">
    <summary>{area.name || '이름 없는 영역'} · 작성 설정{recommended != null && <span>권장 {recommended}자</span>}</summary>
    {!guide && <label className="field">영역 이름
      <input maxLength={60} value={area.name} onChange={event => onChange({ name: event.target.value })}
        onBlur={event => {
          const name = event.target.value.trim() || '본문'
          if (name !== area.name) onChange({ name })
        }} />
    </label>}
    <NumberField label="분량 비율" value={area.ratio ?? 1} min={1} max={100} step={1}
      onChange={ratio => onChange({ ratio: Math.round(ratio) })} />
    {guide ? Object.entries({ material: '소재', guidelines: '작성 지침', cautions: '주의사항', example: '예시' })
      .map(([key, label]) => <label className="field" key={key}>{label}
        <textarea rows={3} value={area[key] ?? ''} onChange={event => onChange({ [key]: event.target.value })} />
      </label>) : <>
      <div className="freeform-fields">
        <NumberField label="영역 글자 크기 (pt)" value={style.fontSize ?? body.fontSize ?? 11} min={6} max={72}
          onChange={fontSize => changeStyle({ fontSize })} />
        <NumberField label="영역 줄 간격 (%)" value={style.lineHeight ?? 150} min={100} max={300}
          onChange={lineHeight => changeStyle({ lineHeight })} />
        <label className="field">영역 글자색<input type="color" value={style.color ?? body.color ?? '#000000'}
          onChange={event => changeStyle({ color: event.target.value })} /></label>
        <label className="checkbox"><input type="checkbox" checked={style.bold ?? body.bold ?? false}
          onChange={event => changeStyle({ bold: event.target.checked })} />영역 굵게</label>
      </div>
    </>}
  </details>
}

export default function WritingSettings({ block, commonStyle, guide, patch }) {
  const { result, failed } = useCapacity(block, commonStyle)
  const current = currentCharacterCount(block)
  const status = capacityStatus(current, result)
  const areas = writingAreas(block)
  return <div className="writing-settings">
    <div role="status" aria-label="작성 분량" className="writing-capacity" data-status={status}>
      <div><span>현재 / 권장 분량</span><strong>{current} / {result?.recommended ?? '…'}자</strong></div>
      {failed && <span>분량을 계산하지 못했어요. 편집과 저장은 계속할 수 있어요.</span>}
      {status === 'warning' && <span>권장 분량을 넘었어요. 계속 입력할 수 있어요.</span>}
      {status === 'overflow' && <span>블록을 {result.overflowLines}줄 초과했어요. 본문이나 글자 크기를 줄이거나 블록을 늘려 주세요.</span>}
    </div>
    {block.mode === 'AI' && <>
      {guide && <label className="field">블록 디자인 요청
        <textarea rows={2} value={block.designRequest ?? ''} placeholder="예) 주요 수치를 남색으로 강조"
          onChange={event => patch({ designRequest: event.target.value })} />
      </label>}
      <p>{guide ? '영역별로 AI에 전달할 내용을 입력하세요.' : '본문 편집에서 커서를 놓고 작성 영역을 삽입하세요.'}
        {areas.length > 1 && ' 비율이 2와 1이면 분량을 2:1로 나눠요.'}</p>
      {areas.map(area => <AreaSettings key={area.id} area={area} guide={guide} body={{ ...commonStyle?.body, ...block.style?.body }}
        recommended={result?.areas?.find(value => value.id === area.id)?.recommended}
        onChange={values => patch(updateArea(block, area.id, values))} />)}
    </>}
  </div>
}

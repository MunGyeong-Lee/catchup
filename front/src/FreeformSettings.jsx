import { useState } from 'react'
import { allSides, clamp, mm } from './freeformLayout.js'

const sides = { top: '위', right: '오른쪽', bottom: '아래', left: '왼쪽' }

export function NumberField({ label, value, onChange, min = 0, max = 297, step = 0.001 }) {
  const [draft, setDraft] = useState(null)
  function commit(event) {
    const next = event.currentTarget.valueAsNumber
    setDraft(null)
    if (Number.isFinite(next) && next !== value) onChange(mm(clamp(next, min, max)))
  }
  return (
    <label className="field">{label}
      <input type="number" step={step} min={min} max={max} value={draft ?? value}
        onChange={event => setDraft(event.target.value)} onBlur={commit}
        onKeyDown={event => {
          if (event.key === 'Enter') { event.preventDefault(); event.currentTarget.blur() }
        }} />
    </label>
  )
}

export function Insets({ label, value, onChange, max = 90 }) {
  return (
    <div className="freeform-fields">
      <NumberField label={label + ' 전체'} value={new Set(Object.values(value)).size === 1 ? value.top : ''}
        max={max} onChange={next => onChange(allSides(next))} />
      {Object.entries(sides).map(([name, direction]) => (
        <NumberField key={name} label={label + ' ' + direction} max={max} value={value[name]}
          onChange={next => onChange({ ...value, [name]: next })} />
      ))}
    </div>
  )
}

function Color({ label, value, onChange }) {
  return (
    <label className="field">{label}
      <input type="color" value={value === 'transparent' || !value ? '#ffffff' : value}
        onChange={event => onChange(event.target.value)} />
    </label>
  )
}

export function Background({ label, value = {}, onChange, transparent, allowImage = true }) {
  const [error, setError] = useState('')
  const patch = values => onChange({ ...value, ...values })
  async function loadImage(event) {
    const file = event.target.files[0]
    event.target.value = ''
    if (!file) return
    setError('')
    if (!['image/png', 'image/jpeg'].includes(file.type) || file.size > 5 * 1024 * 1024) {
      setError('5MB 이하 PNG 또는 JPG를 선택해 주세요.')
      return
    }
    const reader = new FileReader()
    reader.onerror = () => setError('이미지를 읽지 못했어요.')
    reader.onload = () => patch({ image: reader.result, fit: value.fit ?? 'COVER' })
    reader.readAsDataURL(file)
  }

  return (
    <details>
      <summary>{label}</summary>
      <div className="freeform-fields">
        <Color label={label + '색'} value={value.color} onChange={color => patch({ color })} />
        <NumberField label="불투명도 (%)" max={100} step={1} value={mm((value.opacity ?? 1) * 100)}
          onChange={opacity => patch({ opacity: opacity / 100 })} />
      </div>
      {transparent && <button type="button" onClick={() => patch({ color: 'transparent' })}>배경색 지우기</button>}
      {allowImage && <label className="field">{label} 이미지
        <input type="file" accept="image/png,image/jpeg" onChange={loadImage} />
      </label>}
      {allowImage && error && <p role="alert">{error}</p>}
      {allowImage && value.image && (
        <div className="freeform-fields">
          <label className="field">이미지 맞춤
            <select value={value.fit ?? 'COVER'} onChange={event => patch({ fit: event.target.value })}>
              <option value="COVER">채우기</option><option value="CONTAIN">맞추기</option>
              <option value="STRETCH">늘이기</option>
            </select>
          </label>
          <button type="button" onClick={() => patch({ image: undefined })}>이미지 제거</button>
        </div>
      )}
    </details>
  )
}

function Borders({ borders, onChange }) {
  const [side, setSide] = useState('all')
  const border = borders[side === 'all' ? 'top' : side]
  function patch(values) {
    const next = values ? { width: 1, color: '#000000', style: 'SOLID', ...border, ...values } : undefined
    onChange(side === 'all' ? allSides(next) : { ...borders, [side]: next })
  }
  return (
    <details>
      <summary>테두리</summary>
      <div className="freeform-fields">
        <label className="field">방향
          <select value={side} onChange={event => setSide(event.target.value)}>
            <option value="all">전체</option>
            {Object.entries(sides).map(([key, name]) => <option key={key} value={key}>{name}</option>)}
          </select>
        </label>
        <label className="field">선 모양
          <select value={border?.style ?? ''} onChange={event => patch(event.target.value && { style: event.target.value })}>
            <option value="">없음</option><option value="SOLID">실선</option><option value="DOTTED">점선</option>
            <option value="DASHED">파선</option><option value="DOUBLE">이중선</option>
          </select>
        </label>
        {border && <>
          <NumberField min={0.5} max={10} label="두께 (pt)" value={border.width} onChange={width => patch({ width })} />
          <Color label="선 색상" value={border.color} onChange={color => patch({ color })} />
        </>}
      </div>
    </details>
  )
}

export function BlockStyleSettings({ style = {}, type, onChange, commonStyle, allowBackgroundImage }) {
  const { shadow } = style
  const patch = values => onChange({ ...style, ...values })
  const patchShadow = values => patch({ shadow: { ...shadow, ...values } })
  return (
    <>
      <details>
        <summary>블록 본문 서식</summary>
        <TextStyle label="블록 본문" value={{ fontSize: 11, color: '#000000', ...commonStyle?.body, ...style.body }}
          onChange={body => patch({ body })} />
        <button type="button" onClick={() => patch({ body: undefined })}>공통 본문 서식으로 복원</button>
      </details>
      <Background label="블록 배경" allowImage={allowBackgroundImage} value={style.background} onChange={background => patch({ background })} transparent />
      <Borders borders={style.borders ?? {}} onChange={borders => patch({ borders })} />
      <details>
        <summary>내부 여백과 모서리 (mm)</summary>
        <Insets label="여백" value={style.padding ?? allSides(type === 'TEXT' ? 2 : 0)}
          onChange={padding => patch({ padding })} />
        <NumberField label="모서리 반경" max={100} value={style.radius ?? 0} onChange={radius => patch({ radius })} />
      </details>
      <details>
        <summary>그림자</summary>
        <label className="checkbox"><input type="checkbox" checked={!!shadow}
          onChange={event => patch({ shadow: event.target.checked
            ? { color: '#000000', x: 1, y: 2, blur: 3, opacity: 0.25 } : undefined })} />그림자 적용</label>
        {shadow && (
          <div className="freeform-fields">
            <Color label="그림자 색상" value={shadow.color} onChange={color => patchShadow({ color })} />
            <NumberField label="불투명도 (%)" max={100} value={mm(shadow.opacity * 100)}
              onChange={opacity => patchShadow({ opacity: opacity / 100 })} />
            <NumberField label="가로 거리 (mm)" min={-50} max={50} value={shadow.x} onChange={x => patchShadow({ x })} />
            <NumberField label="세로 거리 (mm)" min={-50} max={50} value={shadow.y} onChange={y => patchShadow({ y })} />
            <NumberField label="흐림 (mm)" max={50} value={shadow.blur} onChange={blur => patchShadow({ blur })} />
          </div>
        )}
      </details>
    </>
  )
}

function TextStyle({ label, value, onChange }) {
  return (
    <div className="freeform-fields">
      <NumberField label={label + ' (pt)'} min={6} max={72} value={value.fontSize}
        onChange={fontSize => onChange({ ...value, fontSize })} />
      <Color label={label + ' 글자색'} value={value.color} onChange={color => onChange({ ...value, color })} />
      <label className="checkbox"><input type="checkbox" checked={!!value.bold}
        onChange={event => onChange({ ...value, bold: event.target.checked })} />{label} 굵게</label>
    </div>
  )
}

export function CommonStyleSettings({ value = {}, onChange, applyToAll }) {
  const patch = changes => onChange({ ...value, ...changes })
  return (
    <details>
      <summary>공통 디자인</summary>
      <TextStyle label="제목" value={{ fontSize: 24, color: '#111111', bold: true, ...value.heading }}
        onChange={heading => patch({ heading })} />
      <TextStyle label="소제목" value={{ fontSize: 16, color: '#222222', bold: true, ...value.subheading }}
        onChange={subheading => patch({ subheading })} />
      <TextStyle label="본문" value={{ fontSize: 11, color: '#000000', ...value.body }}
        onChange={body => patch({ body })} />
      <div className="freeform-fields">
        <Color label="강조색" value={value.accentColor ?? '#0066ff'} onChange={accentColor => patch({ accentColor })} />
        <Color label="카드 배경색" value={value.cardColor ?? '#eef4ff'} onChange={cardColor => patch({ cardColor })} />
        <Color label="구분선 색상" value={value.dividerColor ?? '#aaaaaa'} onChange={dividerColor => patch({ dividerColor })} />
        <NumberField label="카드 반경 (mm)" value={value.radius ?? 2} onChange={radius => patch({ radius })} />
        <NumberField label="요소 간격 (mm)" value={value.gap ?? 3} onChange={gap => patch({ gap })} />
      </div>
      {applyToAll && <button type="button" onClick={() => applyToAll({ commonStyle: value })}>모든 페이지에 공통 디자인 적용</button>}
    </details>
  )
}

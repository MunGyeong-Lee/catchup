import { useEffect, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { defaultPhoto, photoGeometry, photoSource } from './photoTransform.js'
import './ImageEditor.css'

const alignmentNames = ['왼쪽 위', '가운데 위', '오른쪽 위', '왼쪽 가운데', '중앙', '오른쪽 가운데', '왼쪽 아래', '가운데 아래', '오른쪽 아래']
const stop = event => event.stopPropagation()

function PhotoFrame({ photo, sourceUrl, onMove }) {
  const frame = useRef(null)
  const drag = useRef(null)
  const [size, setSize] = useState({})
  const [image, setImage] = useState({})
  const src = photoSource(photo, sourceUrl)
  useEffect(() => {
    const observer = new ResizeObserver(([entry]) => setSize(entry.contentRect))
    observer.observe(frame.current)
    return () => observer.disconnect()
  }, [])
  const geometry = size.width && size.height && image.src === src && image.width
    ? photoGeometry(photo, image.width, image.height, size.width, size.height) : null
  const radius = geometry?.radius ?? 0
  const imageStyle = geometry ? {
    width: geometry.width, height: geometry.height, left: geometry.centerX, top: geometry.centerY,
    transform: 'translate(-50%, -50%) scale(' + (photo.flipX ? -1 : 1) + ',' + (photo.flipY ? -1 : 1)
      + ') rotate(' + (photo.rotation ?? 0) + 'deg)',
    opacity: photo.opacity, borderRadius: photo.circle ? 0 : radius,
  } : { visibility: 'hidden' }
  return (
    <div className="photo-frame" data-editing={!!onMove} ref={frame}
      style={{ clipPath: photo.circle ? 'circle(closest-side)' : undefined, borderRadius: photo.circle ? 0 : radius }}
      onPointerDown={event => {
        if (!onMove || !geometry || event.button !== 0) return
        event.preventDefault()
        event.currentTarget.setPointerCapture(event.pointerId)
        const rect = event.currentTarget.getBoundingClientRect()
        drag.current = { geometry, rect, x: event.clientX, y: event.clientY }
      }}
      onPointerMove={event => {
        const start = drag.current
        if (start && event.currentTarget.hasPointerCapture(event.pointerId)) {
          onMove(start.geometry.move((event.clientX - start.x) * size.width / start.rect.width,
            (event.clientY - start.y) * size.height / start.rect.height))
        }
      }} onLostPointerCapture={() => { drag.current = null }}>
      {src && <img key={src} alt="" draggable={false} src={src} style={imageStyle}
        onLoad={({ currentTarget }) => setImage({ src, width: currentTarget.naturalWidth, height: currentTarget.naturalHeight })}
        onError={() => setImage({ src, error: true })} />}
      {!src ? '이미지 없음' : image.src === src && image.error ? '이미지를 불러올 수 없습니다.' : null}
    </div>
  )
}

export function ImageContent({ design, sourceUrl }) {
  return <PhotoFrame photo={design.photo ?? {}} sourceUrl={sourceUrl} />
}

function readPhoto(file) {
  return new Promise((resolve, reject) => {
    const fail = () => reject(new Error('5MB 이하, 2천만 화소 이하의 PNG 또는 JPEG 파일을 선택하세요.'))
    if (!['image/png', 'image/jpeg'].includes(file.type) || file.size > 5 * 1024 * 1024) return fail()
    const reader = new FileReader()
    reader.onerror = fail
    reader.onload = () => {
      const image = new Image()
      image.onerror = fail
      image.onload = () => image.naturalWidth * image.naturalHeight <= 20000000 ? resolve(reader.result) : fail()
      image.src = reader.result
    }
    reader.readAsDataURL(file)
  })
}

function Slider({ label, value, min = 0, max = 100, change }) {
  return <label className="photo-slider">{label}
    <input type="range" aria-label={label} min={min} max={max} value={Math.round(value)}
      onChange={event => change(Number(event.target.value))} />
    <output>{Math.round(value)}%</output>
  </label>
}

/** Keep all transforms local until apply, including replacement of the original file. */
export function ImageEditor({ design, onChange, onClose, sourceUrl, inline = true }) {
  const padding = design.style?.padding ?? {}
  const borders = design.style?.borders ?? {}
  const inset = side => (padding[side] ?? 0) + (borders[side]?.width ?? 0) * 25.4 / 72
  const width = Math.max(0.01, design.width - inset('left') - inset('right'))
  const height = Math.max(0.01, design.height - inset('top') - inset('bottom'))
  const aspectRatio = width / height
  const [photo, setPhoto] = useState(() => ({ ...defaultPhoto, ...design.photo }))
  const [error, setError] = useState('')
  const [loading, setLoading] = useState(false)
  const input = useRef(null)
  const hasImage = !!photoSource(photo, sourceUrl)
  const update = patch => setPhoto(current => ({ ...current, ...patch }))
  const align = patch => update({ offsetX: 0, offsetY: 0, ...patch })
  useEffect(() => {
    const outside = event => {
      if (!event.target.closest('[data-image-editor]')) onClose()
    }
    const escape = event => {
      if (event.key === 'Escape') onClose()
    }
    document.addEventListener('pointerdown', outside, true)
    document.addEventListener('keydown', escape, true)
    return () => {
      document.removeEventListener('pointerdown', outside, true)
      document.removeEventListener('keydown', escape, true)
    }
  }, [onClose])
  const events = { 'data-image-editor': '', onClick: stop, onDoubleClick: stop, onPointerDown: stop, onKeyDown: stop }
  return <>
    {inline && <div className="photo-inline" {...events}>
      <PhotoFrame photo={photo} sourceUrl={sourceUrl} onMove={update} />
    </div>}
    {createPortal(<section className="photo-tools" aria-label="이미지 편집" {...events}>
      <strong>이미지 편집</strong>
      <div className="photo-preview" style={{ aspectRatio,
        width: Math.min(268, 170 * aspectRatio) }}>
        <PhotoFrame photo={photo} sourceUrl={sourceUrl} onMove={update} />
      </div>
      <div className="photo-row">
        <input hidden ref={input} type="file" aria-label="이미지 파일" accept="image/png,image/jpeg" disabled={loading}
          onChange={async event => {
            const file = event.target.files[0]
            if (!file) return
            event.target.value = ''
            setLoading(true)
            setError('')
            try {
              const src = await readPhoto(file)
              setPhoto({ ...defaultPhoto, src })
            } catch (failure) {
              setError(failure.message)
            } finally {
              setLoading(false)
            }
          }} />
        <button type="button" disabled={loading} onClick={() => input.current.click()}>{hasImage ? '이미지 교체' : '이미지 선택'}</button>
        <button type="button" disabled={!hasImage || loading} onClick={() => { setPhoto({ removed: true }); setError('') }}>이미지 제거</button>
      </div>
      {error && <p role="alert">{error}</p>}
      {hasImage && <>
        <small>사진을 드래그해 자를 위치를 조정하세요.</small>
        <div className="photo-row">
          {Object.entries({ CONTAIN: '맞추기', COVER: '채우기', STRETCH: '늘리기' }).map(([fit, label]) =>
            <button type="button" key={fit} aria-pressed={photo.fit === fit} onClick={() => align({ fit, zoom: 1 })}>{label}</button>)}
        </div>
        <div className="photo-row">
          <div className="photo-align" role="group" aria-label="이미지 정렬">
            {alignmentNames.map((label, alignment) => <button type="button" key={label} aria-label={label} title={label}
              aria-pressed={photo.alignment === alignment} onClick={() => align({ alignment })}>●</button>)}
          </div>
          <div className="photo-flips">
            <button type="button" onClick={() => align({ rotation: (photo.rotation + 90) % 360 })}>90° 회전</button>
            <button type="button" aria-pressed={photo.flipX} onClick={() => update({ flipX: !photo.flipX })}>좌우 반전</button>
            <button type="button" aria-pressed={photo.flipY} onClick={() => update({ flipY: !photo.flipY })}>상하 반전</button>
          </div>
        </div>
        <Slider label="확대·축소" min={25} max={500} value={photo.zoom * 100} change={n => update({ zoom: n / 100 })} />
        <Slider label="투명도" value={(1 - photo.opacity) * 100} change={n => update({ opacity: (100 - n) / 100 })} />
        <label className="photo-circle"><input type="checkbox" checked={photo.circle}
          onChange={event => align({ circle: event.target.checked })} /> 원형으로 자르기</label>
        {!photo.circle && <Slider label="모서리" max={50} value={photo.radius} change={radius => update({ radius })} />}
      </>}
      <div className="photo-row">
        <button type="button" disabled={!hasImage} onClick={() => setPhoto({ ...defaultPhoto, ...(photo.src && { src: photo.src }) })}>초기화</button>
        <button type="button" onClick={onClose}>취소</button>
        <button type="button" className="photo-apply" disabled={loading || (!hasImage && !photo.removed)} onClick={() => { onChange(photo); onClose() }}>적용</button>
      </div>
    </section>, document.body)}
  </>
}

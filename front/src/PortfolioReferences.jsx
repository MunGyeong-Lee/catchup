import { apiFetch } from './apiFetch.js'
import { useEffect, useRef, useState } from 'react'
import './PortfolioReferences.css'

const limits = 'PDF·JPG·JPEG·PNG·WebP, 최대 5개, 파일당 20MB, PDF 10쪽, 이미지 4천만 화소 이하'
const fileTypes = '.pdf,.jpg,.jpeg,.png,.webp'

async function referenceRequest(path, options) {
  const response = await apiFetch(path, options)
  const result = await response.json().catch(() => null)
  if (!response.ok || !result || result.error) {
    throw new Error(result?.field_errors?.file || result?.error_message || '레퍼런스 요청에 실패했어요. 다시 시도해 주세요.')
  }
  return result.response
}

function ReferenceFiles({ documentId, disabled, onCountChange }) {
  const [files, setFiles] = useState([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [unavailable, setUnavailable] = useState(false)
  const [reload, setReload] = useState(0)
  const fileInput = useRef(null)
  const replaceId = useRef(null)
  const activeRequest = useRef(null)
  const path = '/api/documents/' + documentId + '/references'
  const countChanged = useRef(onCountChange)
  useEffect(() => { countChanged.current = onCountChange }, [onCountChange])
  useEffect(() => {
    const controller = new AbortController()
    const { signal } = controller
    activeRequest.current = controller
    countChanged.current?.(0)
    referenceRequest(path, { signal }).then(items => {
      if (signal.aborted) return
      setFiles(items)
      countChanged.current?.(items.length)
    }).catch(() => {
      if (signal.aborted) return
      setError('레퍼런스 목록을 불러오지 못했어요.')
      setUnavailable(true)
    }).finally(() => {
      if (!signal.aborted) setLoading(false)
    })
    return () => controller.abort()
  }, [path, reload])

  function choose(id) {
    replaceId.current = id
    fileInput.current.click()
  }

  async function save(id, file) {
    setError('')
    if (file && (!/\.(pdf|jpe?g|png|webp)$/i.test(file.name) || !file.size || file.size > 20 * 1024 * 1024)) {
      setError('파일 형식과 크기를 확인해 주세요. ' + limits)
      return
    }
    const { signal } = activeRequest.current
    setLoading(true)
    try {
      const body = file ? new FormData() : undefined
      if (file) body.append('file', file)
      const saved = await referenceRequest(id ? path + '/' + id : path,
        { method: file ? (id ? 'PUT' : 'POST') : 'DELETE', body, signal })
      if (signal.aborted) return
      const remaining = files.filter(item => item.reference_id !== id)
      const updated = file ? [...remaining, saved] : remaining
      setFiles(updated)
      countChanged.current?.(updated.length)
    } catch (failure) {
      if (!signal.aborted) setError(failure.message)
    } finally {
      if (!signal.aborted) setLoading(false)
    }
  }

  return (
    <section className="portfolio-references" aria-label="디자인 레퍼런스" aria-busy={loading}>
      <header>
        <strong>디자인 레퍼런스 {files.length}/5</strong>
        <input type="file" ref={fileInput} accept={fileTypes} hidden aria-label="레퍼런스 파일"
          disabled={disabled || unavailable || loading}
          onChange={event => {
            const file = event.target.files[0]
            event.target.value = ''
            if (file) save(replaceId.current, file)
          }} />
        <button type="button" disabled={disabled || unavailable || loading || files.length >= 5}
          onClick={() => choose(null)}>파일 추가</button>
      </header>
      <p>{limits}</p>
      <p>파일 변경은 즉시 저장돼요. AI 생성 시 축소한 이미지를 디자인 분석에만 사용해요.</p>
      {files.length > 0 && <ul>{files.map(file => (
        <li key={file.reference_id}>
          <a download href={path + '/' + file.reference_id} title="원본 다운로드">{file.file_name}</a>
          <span>{Math.ceil(file.byte_size / 1024).toLocaleString('ko-KR')} KB</span>
          <button type="button" disabled={disabled || loading} aria-label={file.file_name + ' 교체'}
            onClick={() => choose(file.reference_id)}>교체</button>
          <button type="button" disabled={disabled || loading} aria-label={file.file_name + ' 삭제'}
            onClick={() => save(file.reference_id)}>삭제</button>
        </li>
      ))}</ul>}
      {loading && <p role="status">레퍼런스 처리 중…</p>}
      {error && <p role="alert">{error}</p>}
      {unavailable && <button type="button" onClick={() => {
        setError('')
        setUnavailable(false)
        setLoading(true)
        setReload(value => value + 1)
      }}>목록 다시 불러오기</button>}
    </section>
  )
}

/** A different guide must not reuse a previous document's list or upload target. */
export default function PortfolioReferences({ documentId, disabled, onCountChange }) {
  if (!documentId) return <p>가이드를 먼저 저장한 뒤 디자인 레퍼런스를 첨부할 수 있어요.</p>
  return <ReferenceFiles key={documentId} documentId={documentId} disabled={disabled} onCountChange={onCountChange} />
}

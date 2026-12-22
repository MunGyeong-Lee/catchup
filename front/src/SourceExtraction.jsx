import { useEffect, useRef, useState } from 'react'
import { extractSources, matchesSource, registerCandidate } from './sourceExtraction.js'
import { sourceTypeLabels } from './sourceTypeLabels.js'
import './SourceExtraction.css'

const factTypes = ['CAREER_HISTORY', 'EXPERIENCE', 'CERTIFICATION', 'OTHER_TEXT']

function Original({ file }) {
  const preview = useRef(null)
  const originalLink = useRef(null)
  useEffect(() => {
    const url = URL.createObjectURL(file)
    preview.current.src = url
    originalLink.current.href = url
    return () => URL.revokeObjectURL(url)
  }, [file])
  return <>
    <a ref={originalLink} target="_blank" rel="noopener noreferrer">원본 크게 보기</a>
    {file.type === 'application/pdf'
      ? <iframe ref={preview} title="문서 원본" />
      : <img ref={preview} alt="문서 원본" />}
  </>
}

export default function SourceExtraction({ sourceTypes, SourceField, onDirty, onManual, onList, onSaved, notify }) {
  const [facts, setFacts] = useState(true)
  const [reference, setReference] = useState(false)
  const [file, setFile] = useState(null)
  const [rows, setRows] = useState(null)
  const [existing, setExisting] = useState([])
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const request = useRef(null)
  useEffect(() => () => request.current?.abort(), [])

  async function review() {
    if (request.current) return
    if (!file.size || file.size > 20 * 1024 * 1024) return setError('비어 있지 않은 20MiB 이하 파일을 선택해 주세요.')
    if (!['application/pdf', 'image/png', 'image/jpeg', ...(!reference ? ['image/webp'] : [])].includes(file.type)) {
      return setError('선택한 목적에서 지원하는 파일 형식을 확인해 주세요.')
    }
    const controller = new AbortController()
    request.current = controller
    setBusy(true)
    setError('')
    try {
      const result = facts ? await extractSources(file, controller.signal) : { candidates: [], existing: [] }
      const candidates = result.candidates.map(candidate => ({ ...candidate, id: crypto.randomUUID(), checked: false }))
      if (reference) candidates.push({
        id: crypto.randomUUID(), checked: false, sourceType: 'REFERENCE', sourceName: file.name,
      })
      if (!candidates.length) return setError('추출할 사실이 없어요. 직접 입력하거나 다른 파일을 선택해 주세요.')
      setExisting(result.existing)
      setRows(candidates)
    } catch (failure) {
      if (!controller.signal.aborted) setError(failure.message + ' 직접 입력하거나 다시 시도해 주세요.')
    } finally {
      request.current = null
      setBusy(false)
    }
  }

  function update(id, changes) {
    setRows(previous => previous.map(row => row.id === id ? { ...row, ...changes } : row))
  }

  async function save(selected) {
    if (request.current) return
    const controller = new AbortController()
    request.current = controller
    setBusy(true)
    let saved = 0
    for (const row of selected) {
      if (controller.signal.aborted) return
      try {
        const fields = sourceTypes[row.sourceType].fields
        const sourceId = await registerCandidate(row, fields, file, controller.signal)
        update(row.id, { sourceId, checked: false, error: '' })
        saved++
      } catch (failure) {
        update(row.id, { error: failure.message })
      }
    }
    if (controller.signal.aborted) return
    request.current = null
    setBusy(false)
    if (saved) notify('success', '저장했어요.')
    const pending = rows.some(row => row.checked && !row.sourceId && !selected.includes(row))
    if (saved === selected.length && !pending) onSaved()
  }

  const selected = rows?.filter(row => row.checked && !row.sourceId)
  return (
    <section className="source-extraction" aria-label="문서에서 등록">
      {!rows ? <fieldset className="ui-panel" disabled={busy}>
        <div>
          <strong>등록 목적</strong>
          <label className="checkbox"><input type="checkbox" checked={facts}
            onChange={event => setFacts(event.target.checked)} />정보 추출</label>
          <label className="checkbox"><input type="checkbox" checked={reference}
            onChange={event => setReference(event.target.checked)} />디자인·작성 참고</label>
          {facts && <p>본인 이력서·자기소개서·포트폴리오만 선택하세요. ChatGPT에 문서를 보내 사실 후보를 찾습니다.</p>}
          {reference && <p>선택 등록 시 원본을 레퍼런스로 저장하고 표현을 자동 분석합니다.</p>}
        </div>
        <label className="field">문서 파일
          <input type="file" accept={'application/pdf,image/png,image/jpeg' + (reference ? '' : ',image/webp')}
            onChange={event => {
              const next = event.target.files[0]
              setFile(next)
              onDirty(Boolean(next))
              setError('')
            }} />
          <small>{facts ? 'PDF(최대 10쪽)' : 'PDF'} · PNG · JPEG{!reference && ' · WebP'} / 1개, 최대 20MiB</small>
        </label>
        {error && <div role="alert" className="error">{error}</div>}
        <button type="button" disabled={!file || (!facts && !reference)} onClick={review}>
          {busy ? '문서 확인 중…' : facts ? '정보 추출하기' : '참고 자료 검토'}
        </button>
      </fieldset> : <>
        <div className="ui-panel original">
          <strong>{file.name}</strong>
          <Original file={file} />
        </div>
        <div className="candidate-list">
          <p>원본과 근거를 대조하고 등록할 항목만 선택하세요. 선택하지 않은 항목은 저장되지 않습니다.</p>
          {rows.map((row, index) => {
            const isReference = row.sourceType === 'REFERENCE'
            const duplicate = existing.some(item => matchesSource(row, item))
            const similar = rows.some(other => row !== other && matchesSource(row, other))
            return <fieldset className="ui-panel" key={row.id} disabled={busy || Boolean(row.sourceId)}>
              <label className="checkbox"><input type="checkbox" checked={row.checked}
                onChange={event => update(row.id, { checked: event.target.checked })} />
                {index + 1}. {sourceTypeLabels[row.sourceType]} {row.sourceId ? '저장 완료' : '등록'}
              </label>
              {isReference ? <p>원본 첨부 · 참고 범위 자동</p> : <>
                <blockquote>근거 문구 · {row.evidence}</blockquote>
                {duplicate && <strong>기존 소스와 중복 가능</strong>}
                {similar && <strong>다른 후보와 중복 가능</strong>}
                <label className="field">후보 유형
                  <select value={row.sourceType} onChange={event => update(row.id, { sourceType: event.target.value })}>
                    {factTypes.map(type => <option value={type} key={type}>{sourceTypeLabels[type]}</option>)}
                  </select>
                </label>
              </>}
              <label className="field">소스 이름<input value={row.sourceName}
                onChange={event => update(row.id, { sourceName: event.target.value })} /></label>
              {!isReference && sourceTypes[row.sourceType].fields.map(field =>
                <SourceField key={field.name} field={field} prefix={row.id + '-'} value={row[field.name]}
                  disabled={busy || !!row.sourceId || (row.sourceType === 'CAREER_HISTORY' && field.name === 'endMonth' && row.ongoing)}
                  onChange={(name, value) => update(row.id, name === 'ongoing' && value
                    ? { ongoing: true, endMonth: '' } : { [name]: value })} />)}
              {row.error && <><div role="alert" className="error">{row.error}</div>
                <button type="button" disabled={!row.checked} onClick={() => save([row])}>이 항목 다시 등록</button></>}
            </fieldset>
          })}
          <button type="button" disabled={busy || !selected.length} onClick={() => save(selected)}>
            {busy ? '저장 중…' : '선택 등록 (' + selected.length + ')'}
          </button>
        </div>
      </>}
      <div className="career-editor-actions">
        <button type="button" className="button-muted" disabled={busy} onClick={onList}>등록 취소</button>
        {!rows && <button type="button" className="button-muted" disabled={busy} onClick={onManual}>직접 입력</button>}
      </div>
    </section>
  )
}

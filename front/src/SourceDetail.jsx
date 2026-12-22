import ReferenceAnalysis from './ReferenceAnalysis.jsx'
import { apiFetch } from './apiFetch.js'
import { useEffect, useRef, useState } from 'react'
import CareerLibraryHeader from './CareerLibraryHeader.jsx'
import { PageState } from './UiFeedback.jsx'
import { SourceAttachmentList } from './SourceAttachments.jsx'
import { formatSourceCreatedAt, formatSourceDate, formatSourceMonth } from './sourceDates.js'
import { sourceTypeLabels } from './sourceTypeLabels.js'

function SourceDetailValue({ field, value }) {
  if (field.type === 'scopes') return value.map(scope => field.options[scope]).join(', ')
  if (field.options) return field.options[value] ?? value
  if (field.type === 'checkbox') return value ? '예' : '아니요'
  if (field.type === 'month') return formatSourceMonth(value)
  if (field.type === 'date') return formatSourceDate(value)
  if (field.type === 'url') {
    const link = URL.parse(value)
    if (link && ['http:', 'https:'].includes(link.protocol)) {
      return <a href={link.href} target="_blank" rel="noopener noreferrer">{value}</a>
    }
  }
  return value
}

export default function SourceDetail({ sourceId, sourceTypes, onList, embedded = false, onApproveFact }) {
  const [result, setResult] = useState(null)
  const [retry, setRetry] = useState(0)
  const backButton = useRef(null)
  const timeZone = localStorage.getItem('catchup.timeZone')

  useEffect(() => {
    backButton.current.focus()
  }, [])

  useEffect(() => {
    const controller = new AbortController()
    apiFetch(`/api/sources/${sourceId}`, { signal: controller.signal, cache: 'no-store' })
      .then(async response => {
        if (controller.signal.aborted) return
        if (response.status === 404) {
          setResult({ missing: true })
          return
        }
        if (!response.ok) throw new Error('Source detail load failed')
        const payload = await response.json()
        if (payload.error !== null || !payload.response || !Array.isArray(payload.response.attachments)) {
          throw new Error('Invalid source detail response')
        }
        if (!controller.signal.aborted) setResult({ source: payload.response })
      })
      .catch(() => {
        if (!controller.signal.aborted) setResult({ failed: true })
      })
    return () => controller.abort()
  }, [sourceId, retry])

  const source = result?.source
  const fieldList = sourceTypes[source?.sourceType]?.fields ?? []
  const DetailContainer = embedded ? 'section' : 'main'

  return (
    <div className={embedded ? 'career-editor career-detail-embedded' : 'career-library career-editor'}>
      {!embedded && <CareerLibraryHeader />}
      <DetailContainer className="registration">
        <header className="editor-heading">
          <button ref={backButton} type="button" className="career-editor-back" onClick={onList}>
            {embedded ? '닫기' : '← 소스 목록'}
          </button>
          {source && <span className="career-card-type">{sourceTypeLabels[source.sourceType]}</span>}
          <h1>{source?.name ?? '소스 상세'}</h1>
        </header>
        {!result && <PageState kind="loading" title="소스를 불러오는 중이에요." />}
        {result?.missing && <PageState title="소스를 찾을 수 없어요." />}
        {result?.failed && (
          <PageState kind="error" title="소스를 불러오지 못했어요.">
            <button type="button" onClick={() => { setResult(null); setRetry(value => value + 1) }}>다시 시도</button>
          </PageState>
        )}
        {source && (
          <div className="ui-panel career-detail-panel">
            <dl className="career-detail-fields">
              <div><dt>소스 유형</dt><dd>{sourceTypeLabels[source.sourceType]}</dd></div>
              <div><dt>등록 시각</dt><dd><time dateTime={source.createdAt}>
                {formatSourceCreatedAt(source.createdAt, timeZone)}
              </time></dd></div>
              <div><dt>수정 시각</dt><dd><time dateTime={source.updatedAt}>
                {formatSourceCreatedAt(source.updatedAt, timeZone)}
              </time></dd></div>
              {fieldList.map(field => {
                const value = source[field.name === 'name' ? 'certificateName' : field.name]
                if (value == null || value === '') return null
                return (
                  <div key={field.name} className={field.type === 'textarea' ? 'career-editor-wide' : undefined}>
                    <dt>{field.label}</dt>
                    <dd><SourceDetailValue field={field} value={value} /></dd>
                  </div>
                )
              })}
            </dl>
            {onApproveFact && <button type="button" className="button-primary"
              onClick={() => onApproveFact(source.sourceId, source.updatedAt)}>이 소스만 사본에 반영</button>}
            {source.sourceType === 'REFERENCE' && <ReferenceAnalysis key={source.sourceId} sourceId={source.sourceId} />}
            <section className="career-editor-files" aria-labelledby="source-detail-attachments">
              <h2 id="source-detail-attachments">첨부 파일</h2>
              <SourceAttachmentList sourceId={sourceId} files={source.attachments} />
            </section>
          </div>
        )}
      </DetailContainer>
    </div>
  )
}

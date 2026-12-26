import { useEffect, useState } from 'react'
import { fetchSourcePage } from './sourceRequests.js'

async function loadSources(type, signal) {
  const items = []
  for (let page = 1; ; page++) {
    const result = await fetchSourcePage(page, type, signal)
    items.push(...result.items)
    if (page >= result.totalPages) return items
  }
}

function useSourceOptions(type) {
  const [items, setItems] = useState(null)
  useEffect(() => {
    const controller = new AbortController()
    const { signal } = controller
    loadSources(type, signal).then(result => {
      if (!signal.aborted) setItems(result)
    }).catch(() => {
      if (!signal.aborted) setItems(false)
    })
    return () => controller.abort()
  }, [type])
  return items
}

export default function GuideSourceOptions({ selection, onChange }) {
  const references = useSourceOptions('REFERENCE')
  const companies = useSourceOptions('TARGET_COMPANY')
  const { referenceIds, companyId } = selection
  return <section className="career-editor-wide">
    <p>참고 자료와 지원회사는 이번 적용 검토에만 사용해요. 가이드에는 이름과 지침만 저장돼요.</p>
    {references === null ? <p>레퍼런스를 불러오는 중…</p> : !references ?
      <p role="alert">레퍼런스를 불러오지 못했어요.</p> : <fieldset><legend>레퍼런스 · 복수 선택</legend>
      {!references.length && <small>등록된 레퍼런스가 없어요.</small>}
      {references.map(({ sourceId, name }) => <label className="checkbox" key={sourceId}>
        <input type="checkbox" checked={referenceIds.includes(sourceId)}
          onChange={event => onChange({ ...selection, referenceIds: event.target.checked
            ? [...referenceIds, sourceId] : referenceIds.filter(id => id !== sourceId) })} />{name}
      </label>)}
    </fieldset>}
    {companies === null ? <p>지원회사를 불러오는 중…</p> : !companies ?
      <p role="alert">지원회사를 불러오지 못했어요.</p> : <label>지원회사
      <select value={companyId ?? ''} onChange={event => onChange({ ...selection, companyId: Number(event.target.value) || null })}>
        <option value="">선택 안 함</option>
        {companies.map(({ sourceId, name }) => <option key={sourceId} value={sourceId}>{name}</option>)}
      </select>
    </label>}
  </section>
}

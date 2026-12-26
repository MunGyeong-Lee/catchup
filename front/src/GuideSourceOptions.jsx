import { useEffect, useState } from 'react'
import { fetchSourcePage } from './careerRequests.js'
import { apiFetch } from './apiFetch.js'
import { personalInstructions } from './guideSource.js'

async function loadSources(type, signal) {
  const items = []
  for (let page = 1; ; page++) {
    const result = await fetchSourcePage(page, type, signal)
    items.push(...result.items)
    if (page >= result.totalPages) return items
  }
}

export default function GuideSourceOptions({ selection, onChange, onImport }) {
  const [options, setOptions] = useState(null)
  const [failed, setFailed] = useState(false)
  useEffect(() => {
    const controller = new AbortController()
    const { signal } = controller
    async function load() {
      const [references, companies, response] = await Promise.all([
        loadSources('REFERENCE', signal), loadSources('TARGET_COMPANY', signal),
        apiFetch('/api/writing-preferences', { signal }),
      ])
      if (!response.ok) throw new Error('Preferences unavailable')
      const { personal } = (await response.json()).response
      if (!signal.aborted) setOptions({ references, companies, personal })
    }
    load().catch(() => { if (!signal.aborted) setFailed(true) })
    return () => controller.abort()
  }, [])

  if (failed) return <p role="alert">개인 설정과 참고 자료를 불러오지 못했어요. 지침은 직접 작성할 수 있어요.</p>
  if (!options) return <p>작성 설정을 불러오는 중…</p>
  const { personal, references, companies } = options
  const instructions = personalInstructions(personal)
  const { referenceIds, companyId } = selection
  return <section className="career-editor-wide">
    {(instructions || personal.references?.length > 0) && <button type="button" className="button-muted" onClick={() => {
      if (instructions) onImport(instructions)
      const favorites = references.filter(item => personal.references?.includes(item.sourceId))
      onChange({ ...selection, referenceIds: [...new Set([...referenceIds, ...favorites.map(item => item.sourceId)])] })
    }}>개인 작성 설정 추가 및 즐겨찾기 선택</button>}
    <p>참고 자료와 지원회사는 이번 적용 검토에만 사용해요. 가이드에는 이름과 지침만 저장돼요.</p>
    <fieldset><legend>레퍼런스 · 복수 선택</legend>
      {!references.length && <small>등록된 레퍼런스가 없어요.</small>}
      {references.map(({ sourceId, name }) => <label className="checkbox" key={sourceId}>
        <input type="checkbox" checked={referenceIds.includes(sourceId)}
          onChange={event => onChange({ ...selection, referenceIds: event.target.checked
            ? [...referenceIds, sourceId] : referenceIds.filter(id => id !== sourceId) })} />{name}
      </label>)}
    </fieldset>
    <label>지원회사
      <select value={companyId ?? ''} onChange={event => onChange({ ...selection, companyId: Number(event.target.value) || null })}>
        <option value="">선택 안 함</option>
        {companies.map(({ sourceId, name }) => <option key={sourceId} value={sourceId}>{name}</option>)}
      </select>
    </label>
  </section>
}

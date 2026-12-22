import { useEffect, useState } from 'react'
import { fetchSourcePage } from './careerRequests.js'
import { resolveField, writingPositions } from './writingScopes.js'
import './WritingScopes.css'

export default function WritingScopes({ pages, settings = {}, onChange, documentMode = false, pageEdits = {} }) {
  const [position, setPosition] = useState('global')
  const [expanded, setExpanded] = useState(false)
  const [sources, setSources] = useState([])
  const [failed, setFailed] = useState(false)
  const positions = writingPositions(pages)
  const key = positions.some(([id]) => id === position) ? position : 'global'
  const level = documentMode ? 'overrides' : 'defaults'
  const scope = settings[level]?.[key] ?? {}
  const names = { ...Object.fromEntries(sources.map(source => [source.sourceId, source])), ...settings.copies }
  const selected = resolveField(settings, key, 'references').value ?? []

  useEffect(() => {
    if (!expanded) return
    const controller = new AbortController()
    async function load() {
      const first = await fetchSourcePage(1, 'REFERENCE', controller.signal)
      const items = [...first.items]
      for (let page = 2; page <= first.totalPages; page++) {
        items.push(...(await fetchSourcePage(page, 'REFERENCE', controller.signal)).items)
      }
      if (!controller.signal.aborted) {
        setSources(items)
        setFailed(false)
      }
    }
    load().catch(() => { if (!controller.signal.aborted) setFailed(true) })
    return () => controller.abort()
  }, [expanded])

  function change(field, value) {
    const next = { ...scope, [field]: value }
    if (value === undefined) delete next[field]
    const scopes = { ...settings[level], [key]: next }
    if (!Object.keys(next).length) delete scopes[key]
    onChange({ ...settings, [level]: scopes })
  }

  function directSetting(field) {
    if (!documentMode || key === 'global') return null
    for (const [index, page] of pages.entries()) {
      const edit = pageEdits[index + 1]
      if (!edit) continue
      if (field === 'tone' && page.blocks?.some(block => 'b' + block.id === key)) {
        const block = edit.blocks?.[key.slice(1)]
        if (block?.directStyle?.trim()) return block.directStyle
        if (block?.styleSource) return '문체 레퍼런스 #' + block.styleSource.sourceId
      }
      if (field === 'rules' && key.startsWith(`p${page.id}_`)) {
        return edit.paragraphs?.[key.split('_')[1]]?.trim()
      }
    }
  }

  function result(field) {
    const direct = directSetting(field)
    if (direct) return <small>문서 직접 입력 · {direct}</small>
    const { value, origin } = resolveField(settings, key, field)
    const label = Array.isArray(value) ? value.map(id => names[id]?.name ?? id).join(', ')
      : typeof value === 'boolean' ? (value ? 'AI 작성' : '직접 작성') : value
    return <small>{origin}{value != null && ' · ' + (label || '사용 안 함')}</small>
  }

  return <section className="writing-scopes">
    {!!settings.detached?.length && <p role="alert">연결 해제 · {settings.detached.join(', ')} — 삭제되거나 유형이 변경되어 재생성에서 제외됩니다. 기존 본문은 유지됩니다.</p>}
    {settings.changed?.map(id => <label key={id}>
      <input type="checkbox" checked={settings.refresh?.includes(id) ?? false} onChange={event => onChange({
        ...settings, refresh: event.target.checked ? [...(settings.refresh ?? []), id] : settings.refresh.filter(item => item !== id),
      })} />{settings.copies[id].name} 원본 변경 반영 (저장 시 적용)
    </label>)}
    <details onToggle={event => setExpanded(event.currentTarget.open)}>
      <summary>레퍼런스와 작성 설정</summary>
      <label>적용 범위<select value={key} onChange={event => setPosition(event.target.value)}>
        {positions.map(([id, label]) => <option key={id} value={id}>{label}</option>)}
      </select></label>
      <fieldset><legend>레퍼런스</legend>
        <small>분석 결과만 표현에 참고합니다. 분석이 끝나면 문서에서 변경 반영을 선택할 수 있어요.</small><br />
        {result('references')}
        <div className="writing-options">
          <button type="button" onClick={() => change('references', undefined)}>상속</button>
          <button type="button" onClick={() => change('references', [])}>모두 해제</button>
        </div>
        {failed && <p role="alert">자료를 불러오지 못했어요. 접었다 다시 열어 주세요.</p>}
        {sources.map(({ sourceId, name }) => <label key={sourceId}>
          <input type="checkbox" checked={selected.includes(sourceId)} onChange={event =>
            change('references', event.target.checked ? [...selected, sourceId] : selected.filter(id => id !== sourceId))} />{name}
        </label>)}
      </fieldset>
      {[['rules', '작성 규칙'], ['tone', '문체'], ['design', '디자인'], ['exclusions', '제외 표현'], ['length', '분량']].map(([field, label]) =>
        <div key={field}><label>{label}<input value={scope[field] ?? ''} placeholder="상속"
          onChange={event => change(field, event.target.value)} /></label>
          {result(field)} <button type="button" onClick={() => change(field, '')}>{label} 해제</button>
          <button type="button" onClick={() => change(field, undefined)}>{label} 상속</button>
        </div>)}
      <label>AI 작성 여부<select value={scope.ai ?? ''} onChange={event =>
        change('ai', event.target.value === '' ? undefined : event.target.value === 'true')}>
        <option value="">상속</option><option value="true">AI 작성</option><option value="false">직접 작성</option>
      </select></label>
      {result('ai')}
    </details>
  </section>
}

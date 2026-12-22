import { useEffect, useState } from 'react'
import { apiFetch } from './apiFetch.js'
import { fetchSourcePage } from './careerRequests.js'
import { templateDocumentTypes } from './templateDraft.js'

const fields = [
  ['tone', '기본 문체', 300], ['design', '디자인 방향', 500],
  ['rules', '작성 방향', 2000], ['exclusions', '제외 표현', 1000],
]

export default function WritingPreferences({ saved, templates, onSave, onReload, busy, saving, setSaving }) {
  const [draft, setDraft] = useState(saved.personal)
  const [defaults, setDefaults] = useState(saved.templates)
  const [open, setOpen] = useState(false)
  const [sources, setSources] = useState([])
  const [failed, setFailed] = useState(false)
  const [error, setError] = useState('')
  const selected = draft.references ?? []

  useEffect(() => {
    if (!open) return
    const controller = new AbortController()
    async function load() {
      const items = []
      let page = 1
      while (true) {
        const result = await fetchSourcePage(page, 'REFERENCE', controller.signal)
        items.push(...result.items)
        if (page++ >= result.totalPages) break
      }
      if (!controller.signal.aborted) {
        setSources(items)
        setFailed(false)
      }
    }
    load().catch(() => { if (!controller.signal.aborted) setFailed(true) })
    return () => controller.abort()
  }, [open])

  async function save(reset) {
    setSaving(true)
    setError('')
    try {
      const response = await apiFetch('/api/writing-preferences', {
        method: 'PUT', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ revision: saved.revision, ...(!reset && { ...draft, templates: defaults }) }),
      })
      const body = await response.json()
      if (!response.ok || !body.response?.revision) {
        setError(response.status === 409 ? '다른 화면에서 설정이 변경됐어요.' : '선택한 자료와 템플릿을 확인해 주세요.')
        return
      }
      onSave(body.response)
    } catch {
      setError('저장 결과를 확인하지 못했어요.')
    } finally {
      setSaving(false)
    }
  }

  return <details className="writing-preferences" onToggle={event => setOpen(event.currentTarget.open)}>
    <summary>개인 작성 설정</summary>
    <small>저장하면 지금 만드는 문서부터 적용돼요. 기존 문서와 직접 지정한 값은 유지돼요.</small>
    {open && <div>
      {fields.map(([key, label, maxLength]) => <label key={key}>{label}
        <input disabled={saving || busy} maxLength={maxLength} value={draft[key] ?? ''}
          onChange={event => setDraft({ ...draft, [key]: event.target.value })} />
      </label>)}
      <fieldset disabled={saving || busy}><legend>유형별 기본 템플릿</legend>
        {Object.entries(templateDocumentTypes).map(([type, name]) => <label key={type}>{name}
          <select value={defaults[type] ?? ''} onChange={event =>
            setDefaults({ ...defaults, [type]: Number(event.target.value) || undefined })}>
            <option value="">기본값 없음</option>
            {templates.filter(item => item.document_type === type).map(item =>
              <option key={item.template_id} value={item.template_id}>{item.title}</option>)}
          </select>
        </label>)}
      </fieldset>
      <fieldset disabled={saving || busy}><legend>즐겨찾기 레퍼런스</legend>
        {failed && <p role="alert">목록을 불러오지 못했어요. 접었다 다시 열어 주세요.</p>}
        {sources.map(({ sourceId, name }) => <label key={sourceId}>
          <input type="checkbox" checked={selected.includes(sourceId)} onChange={event =>
            setDraft({ ...draft, references: event.target.checked ? [...selected, sourceId]
              : selected.filter(id => id !== sourceId) })} />{name}
        </label>)}
        {!failed && !sources.length && <small>선택할 레퍼런스가 없어요.</small>}
      </fieldset>
      <div className="writing-options">
        <button type="button" disabled={saving || busy} onClick={() => save(false)}>개인 설정 저장</button>
        <button type="button" disabled={saving || busy} onClick={() => save(true)}>개인 설정 초기화</button>
      </div>
      {error && <p role="alert">{error}</p>}
      <button type="button" disabled={busy || saving} onClick={onReload}>저장된 설정 다시 불러오기</button>
    </div>}
  </details>
}

import { WorkspaceContext, useUnsavedChanges, useWorkspaceNavigation } from './workspaceNavigation.js'
import { apiFetch } from './apiFetch.js'
import { useCallback, useContext, useEffect, useLayoutEffect, useRef, useState } from 'react'
import SourceExtraction from './SourceExtraction.jsx'
import GuideSourceOptions from './GuideSourceOptions.jsx'
import { guideSaved } from './guideSource.js'
import { sourcePayload } from './sourceExtraction.js'
import SourceDetail from './SourceDetail.jsx'
import SourceList from './SourceList.jsx'
import TemplateEditor from './TemplateEditor.jsx'
import GuideEditor from './GuideEditor.jsx'
import { deleteGuide } from './careerRequests.js'
import GuideList from './GuideList.jsx'
import { createGenerationFeed } from './generationJobRequests.js'
import CareerLibraryHeader from './CareerLibraryHeader.jsx'
import { PageState } from './UiFeedback.jsx'
import { SessionContext } from './sessionContext.js'
import ToastBar from './ToastBar.jsx'
import { sourceTypeLabels } from './sourceTypeLabels.js'
import DocumentWorkspace, { DocumentList } from './document/workspace/DocumentWorkspace.jsx'
import DocumentTemplates from './document/templates/DocumentTemplates.jsx'

const documentsEnabled = import.meta.env.VITE_CATCHUP_DOCUMENTS_ENABLED === 'true'

const sourceTypes = {
  CAREER_HISTORY: {
    fields: [
      { name: 'organization', label: '소속명', required: true },
      { name: 'historyType', label: '이력 구분', required: true, options: {
        WORK: '근무', STUDY: '학업', TRAINING: '교육', OTHER: '기타',
      } },
      { name: 'startMonth', label: '시작일', type: 'month', required: true },
      { name: 'role', label: '직무·전공·과정명' },
      { name: 'ongoing', label: '진행 중', type: 'checkbox' },
      { name: 'endMonth', label: '종료일', type: 'month' },
      { name: 'description', label: '상세 설명', type: 'textarea' },
    ],
  },
  EXPERIENCE: {
    fields: [
      { name: 'title', label: '경험 제목', required: true },
      { name: 'contribution', label: '내가 한 일', type: 'textarea', required: true },
      { name: 'startMonth', label: '시작일', type: 'month' },
      { name: 'endMonth', label: '종료일', type: 'month' },
      { name: 'organization', label: '소속 또는 팀' },
      { name: 'outcome', label: '결과와 성과', type: 'textarea' },
      { name: 'technologies', label: '사용한 기술' },
      { name: 'relatedLink', label: '관련 링크', type: 'url' },
    ],
  },
  CERTIFICATION: {
    fields: [
      { name: 'name', label: '자격증 이름', required: true },
      { name: 'issuedOn', label: '취득일', type: 'date', required: true },
      { name: 'issuer', label: '발급 기관' },
      { name: 'expiresOn', label: '만료일', type: 'date' },
      { name: 'certificateNumber', label: '자격증 번호' },
      { name: 'verificationLink', label: '확인 링크', type: 'url' },
    ],
  },
  TARGET_COMPANY: {
    fields: [
      { name: 'companyName', label: '회사명', required: true },
      { name: 'jobTitle', label: '지원 직무' },
      { name: 'content', label: '회사·공고 메모', type: 'textarea' },
      { name: 'idealCandidateProfile', label: '인재상', type: 'textarea' },
      { name: 'jobDescription', label: '직무 기술서 (JD)', type: 'textarea' },
    ],
  },
  REFERENCE: {
    fields: [
      { name: 'referenceScopes', label: '참고 범위', type: 'scopes', options: {
        AUTO: '자동', LAYOUT: '레이아웃', STRUCTURE: '구성', WRITING_STYLE: '문체 및 어투', VISUAL_STYLE: '시각 스타일',
      } },
      { name: 'content', label: '참고 본문 (파일이 없으면 필수)', type: 'textarea' },
    ],
  },
  GUIDE: {
    fields: [{ name: 'content', label: '작성 지침', type: 'textarea', required: true }],
  },
  OTHER_TEXT: {
    fields: [
      { name: 'content', label: '본문', type: 'textarea', required: true },
    ],
  },
}

function SourceDropdown({ id, name, required, disabled, value, options, onChange, ...accessibility }) {
  const [activeIndex, setActiveIndex] = useState(null)
  const trigger = useRef(null)
  const entries = Object.entries(options)
  const selectedIndex = entries.findIndex(([key]) => key === value)
  const open = activeIndex !== null
  const listId = `${id}-options`
  const optionId = index => `${listId}-${index}`

  function chooseOption(index) {
    onChange(entries[index][0])
    setActiveIndex(null)
  }

  function handleKeyDown(event) {
    switch (event.key) {
      case 'ArrowDown':
      case 'ArrowUp': {
        event.preventDefault()
        const direction = event.key === 'ArrowDown' ? 1 : -1
        setActiveIndex(index => index === null ? Math.max(selectedIndex, 0)
          : Math.max(0, Math.min(entries.length - 1, index + direction)))
        break
      }
      case 'Home':
      case 'End':
        if (open) {
          event.preventDefault()
          setActiveIndex(event.key === 'Home' ? 0 : entries.length - 1)
        }
        break
      case 'Enter':
      case ' ':
        if (open) {
          event.preventDefault()
          chooseOption(activeIndex)
        }
        break
      case 'Escape':
        if (open) {
          event.preventDefault()
          setActiveIndex(null)
        }
        break
    }
  }

  return (
    <div className="career-dropdown">
      {required && (
        <select className="career-dropdown-validation" tabIndex={-1} aria-hidden="true"
          required disabled={disabled} name={name} value={value}
          onChange={event => onChange(event.target.value)}
          onInvalid={event => {
            event.preventDefault()
            trigger.current?.focus()
          }}>
          {entries.map(([key, label]) => <option key={key} value={key}>{label}</option>)}
        </select>
      )}
      <button ref={trigger} className="career-dropdown-trigger" type="button" role="combobox"
        id={id} disabled={disabled} aria-required={required} aria-expanded={open}
        aria-controls={listId} aria-activedescendant={open ? optionId(activeIndex) : undefined}
        {...accessibility}
        onClick={() => setActiveIndex(index => index === null ? Math.max(selectedIndex, 0) : null)}
        onKeyDown={handleKeyDown} onBlur={() => setActiveIndex(null)}>
        {options[value] ?? entries[0][1]}
      </button>
      <ul className="career-dropdown-options" id={listId} role="listbox" hidden={!open}
        aria-labelledby={id}>
        {entries.map(([key, label], index) => (
          <li key={key} id={optionId(index)} role="option" aria-selected={key === value}
            data-active={open && index === activeIndex ? '' : undefined}
            onMouseMove={() => setActiveIndex(index)}
            onMouseDown={event => event.preventDefault()} onClick={() => chooseOption(index)}>
            {label}
          </li>
        ))}
      </ul>
    </div>
  )
}

function SourceField({ field, value, error, onChange, disabled, prefix }) {
  const { name, label, required, options, type = 'text' } = field
  const fieldProps = {
    id: `${prefix}${name}`,
    name,
    required,
    disabled,
    'aria-invalid': error ? true : undefined,
    'aria-describedby': error ? `${prefix}${name}-error` : undefined,
  }
  const textProps = { ...fieldProps, value: value ?? '', onChange: event => onChange(name, event.target.value) }

  if (type === 'checkbox') {
    return (
      <label className="checkbox" htmlFor={`${prefix}${name}`}>
        <input {...fieldProps} type="checkbox" checked={value ?? false}
          onChange={event => onChange(name, event.target.checked)} />
        {label}
      </label>
    )
  }

  return (
    <div className="field">
      <label htmlFor={`${prefix}${name}`}>{label}{required && <span className="required" aria-hidden="true">*</span>}</label>
      {options ? (
        <SourceDropdown {...fieldProps} value={value ?? ''} options={{ '': '선택해 주세요', ...options }}
          onChange={nextValue => onChange(name, nextValue)} />
      ) : type === 'textarea' ? (
        <textarea {...textProps} rows={4} />
      ) : (
        <input {...textProps} type={type}
          className={(type === 'date' || type === 'month') && !value ? 'career-date-empty' : undefined} />
      )}
      {error && <small id={`${prefix}${name}-error`} className="error">{error}</small>}
    </div>
  )
}

function SourceForm({ embedded, edit, onList, onSaved, notify }) {
  const [extracting, setExtracting] = useState(false)
  const [documentDirty, setDocumentDirty] = useState(false)
  const { navigate, location } = useContext(WorkspaceContext)
  const [sourceType, setSourceType] = useState(edit?.sourceType ?? 'CAREER_HISTORY')
  const [sourceName, setSourceName] = useState(edit?.name ?? '')
  const [selection, setSelection] = useState({ referenceIds: [], companyId: null })
  const isGuide = sourceType === 'GUIDE'
  const [drafts, setDrafts] = useState(() => {
    if (!edit) return {}
    const storedFields = sourceTypes[edit.sourceType].fields.flatMap(({ name }) => {
      const value = edit[name === 'name' ? 'certificateName' : name]
      return value == null ? [] : [[name, value]]
    })
    return { [edit.sourceType]: Object.fromEntries(storedFields) }
  })
  const [fieldErrors, setFieldErrors] = useState({})
  const [submitting, setSubmitting] = useState(false)
  const submissionInProgress = useRef(false)
  const [files, setFiles] = useState([])
  const [requestId, setRequestId] = useState(null)
  const [removedIds, setRemovedIds] = useState([])
  const snapshot = JSON.stringify([sourceType, sourceName, drafts])
  const [baseline] = useState(snapshot)
  const manualDirty = snapshot !== baseline || files.length > 0 || removedIds.length > 0
  useUnsavedChanges(documentDirty || manualDirty)

  function showManualForm() {
    setExtracting(false)
    setDocumentDirty(false)
  }

  function finishExtraction() {
    if (manualDirty) return showManualForm()
    navigate({ screen: 'list', category: '', pages: { ...location.pages, sources: 1 } }, true)
  }

  const details = drafts[sourceType] ?? {}
  const prefix = edit ? 'edit-' : ''
  const sourceTypeFields = sourceTypes[sourceType].fields
  const dateFields = sourceTypeFields.filter(isDateSectionField)

  function isDateSectionField({ name, type }) {
    return type === 'month' || type === 'date' || name === 'ongoing'
  }

  function renderDetailField(field) {
    if (field.type === 'scopes') {
      const scopes = details.referenceScopes ?? ['AUTO']
      function toggleScope(scope) {
        const selected = scopes.filter(value => value !== 'AUTO' && value !== scope)
        if (scope !== 'AUTO' && !scopes.includes(scope)) selected.push(scope)
        changeField(field.name, scope === 'AUTO' || !selected.length ? ['AUTO'] : selected)
      }
      return (
        <div className="career-editor-wide" key={field.name} role="group" aria-label={field.label}>
          <strong>{field.label}</strong>
          <div className="reference-scopes">
            {Object.entries(field.options).map(([scope, label]) => (
              <label className="checkbox" key={scope}>
                <input type="checkbox" checked={scopes.includes(scope)} onChange={() => toggleScope(scope)} />
                {label}
              </label>
            ))}
          </div>
          <small>자동 또는 여러 범위를 선택하세요. 가이드 문체로 쓰려면 문체 및 어투를 선택하세요.</small>
          {fieldErrors.referenceScopes && <small role="alert">{fieldErrors.referenceScopes}</small>}
        </div>
      )
    }
    return (
      <div key={field.name} className={field.type === 'textarea' || field.name === 'ongoing' ? 'career-editor-wide' : undefined}>
        <SourceField field={field} prefix={field.name === 'name' ? `${prefix}details-` : prefix}
          value={details[field.name]} error={fieldErrors[validationFieldName(field.name)]} onChange={changeField}
          disabled={field.name === 'endMonth' && Boolean(details.ongoing)} />
      </div>
    )
  }

  function changeSourceType(nextSourceType) {
    setSourceType(nextSourceType)
    setRequestId(null)
    setFieldErrors({})
  }

  function validationFieldName(name) {
    return name === 'name' ? 'certificateName' : name
  }

  function changeField(name, value) {
    setRequestId(null)
    setDrafts(previous => {
      const updatedDetails = { ...previous[sourceType], [name]: value }
      if (name === 'ongoing' && value) delete updatedDetails.endMonth
      return { ...previous, [sourceType]: updatedDetails }
    })
    setFieldErrors(previous => ({ ...previous, [validationFieldName(name)]: undefined }))
  }

  async function submitSource(event) {
    event.preventDefault()
    if (submissionInProgress.current) return
    const copying = edit?.sourceType === 'GUIDE' && isGuide && event.nativeEvent.submitter?.value === 'copy'
    const updating = edit && !copying
    if (isGuide && (files.length || edit?.attachments.some(file => !removedIds.includes(file.attachmentId)))) {
      notify('error', '가이드를 저장하려면 첨부 파일을 모두 해제해 주세요.')
      return
    }

    const oversizedFile = files.find(file => file.size === 0 || file.size > 20 * 1024 * 1024)
    if (oversizedFile || files.reduce((total, file) => total + file.size, 0) > 100 * 1024 * 1024) {
      const message = oversizedFile
        ? `${oversizedFile.name}: 비어 있거나 파일당 20MiB를 초과합니다.`
        : '첨부 파일 합계는 100MiB 이하여야 합니다.'
      setFieldErrors({ attachments: message })
      notify('error', message)
      return
    }
    const payload = sourcePayload(sourceType, sourceName, details)
    if (updating) {
      payload.attachment_ids = edit.attachments
        .filter(attachment => !removedIds.includes(attachment.attachmentId))
        .map(attachment => attachment.attachmentId)
    }
    const json = JSON.stringify(payload)
    let body = json
    if (files.length) {
      const uploadId = requestId ?? crypto.randomUUID()
      setRequestId(uploadId)
      body = new FormData()
      body.append('source', new Blob([json], { type: 'application/json' }))
      body.append('requestId', uploadId)
      for (const file of files) body.append('files', file)
    }

    submissionInProgress.current = true
    setSubmitting(true)
    setFieldErrors({})
    try {
      const response = await apiFetch(updating ? `/api/sources/${edit.sourceId}` : '/api/sources', {
        method: updating ? 'PUT' : 'POST',
        headers: files.length ? undefined : { 'Content-Type': 'application/json' },
        body,
      })
      const payload = await response.json().catch(() => null)
      if (!response.ok) {
        const fields = payload?.field_errors ?? (response.status === 413
          ? { attachments: payload?.error_message ?? '첨부 파일 크기 제한을 초과했어요.' } : {})
        setFieldErrors(fields)
        notify('error', payload?.error_message ?? '소스를 저장하지 못했어요. 잠시 후 다시 시도해 주세요.')
        return
      }
      const registered = payload?.response
      if (response.status !== (updating ? 200 : 201) || payload?.error !== null || !registered?.sourceId) {
        throw new Error('Invalid registration response')
      }
      notify('success', '저장했어요.')
      if (isGuide) {
        const review = window.confirm('기존 문서에 이 지침을 적용할지 검토할까요? 문서별로 승인하기 전에는 본문이 바뀌지 않아요.')
        guideSaved(registered.sourceId, selection.referenceIds, selection.companyId, review)
      }
      if (!edit) {
        setFiles([])
        setRequestId(null)
        setSourceName('')
        setDrafts(previous => ({ ...previous, [sourceType]: {} }))
      }
      onSaved(registered.sourceId)
    } catch {
      notify('error', '소스를 저장하지 못했어요. 잠시 후 다시 시도해 주세요.')
    } finally {
      submissionInProgress.current = false
      setSubmitting(false)
    }
  }

  return (
    <main className="registration">
      <header className="editor-heading">
        <button type="button" className="career-editor-back" disabled={submitting} onClick={onList}>{embedded ? '닫기' : '← 소스 목록'}</button>
        <h1>{edit ? '소스 수정' : '소스 등록'}</h1>
        {!embedded && !edit && !extracting && <button type="button" className="button-muted" disabled={submitting}
          onClick={() => setExtracting(true)}>문서에서 등록</button>}
      </header>
      {extracting ? <SourceExtraction sourceTypes={sourceTypes} SourceField={SourceField} onDirty={setDocumentDirty}
        onManual={showManualForm} onList={onList} notify={notify} onSaved={finishExtraction} />
        : <form className="ui-panel" onSubmit={submitSource}
        onInvalid={() => notify('error', '필수 입력과 입력 형식을 확인해 주세요.')}>
        <fieldset disabled={submitting}>
          <div className="field">
            <label htmlFor={`${prefix}source-type`}>소스 유형</label>
            <SourceDropdown id={`${prefix}source-type`} name="sourceType" value={sourceType}
              options={sourceTypeLabels}
              onChange={changeSourceType} />
          </div>
          <div className="career-editor-fields">
            <h2 className="career-editor-wide">기본 정보</h2>
            <div className="career-editor-wide">
              <SourceField field={{ name: 'name', label: '소스 이름', required: true }} prefix={prefix}
                value={sourceName} error={fieldErrors.name} onChange={(_, value) => {
                  setSourceName(value)
                  setRequestId(null)
                  setFieldErrors(previous => ({ ...previous, name: undefined }))
                }} />
            </div>
            {sourceTypeFields.filter(field => !isDateSectionField(field)).map(renderDetailField)}
            {isGuide && <>
              {edit?.sourceType === 'GUIDE' && <p className="career-editor-wide">원본을 저장하면 공유 중인 모든 문서가 같은 지침을 참조해요. 따로 쓰려면 새 가이드로 복사하세요.</p>}
              <GuideSourceOptions selection={selection} onChange={setSelection}
                onImport={text => changeField('content', [details.content, text].filter(Boolean).join('\n\n'))} />
            </>}
          </div>
          {dateFields.length > 0 && (
            <section className="career-editor-fields" aria-labelledby={`${prefix}source-dates-title`}>
              <h2 id={`${prefix}source-dates-title`} className="career-editor-wide">날짜</h2>
              {dateFields.filter(field => field.name !== 'ongoing').map(renderDetailField)}
              {dateFields.filter(field => field.name === 'ongoing').map(renderDetailField)}
            </section>
          )}
          {(!isGuide || files.length > 0 || edit?.attachments.length > 0) && <div className="career-editor-files">
            <h2>첨부 파일</h2>
            {edit?.attachments.length > 0 && (
              <div className="field">
                <p>기존 첨부 파일</p>
                <ul className="attachment-list">
                  {edit.attachments.map(file => {
                    const removed = removedIds.includes(file.attachmentId)
                    return (
                      <li key={file.attachmentId}>
                        {file.name}{' '}
                        <button type="button" onClick={() => {
                          setRemovedIds(previous => removed
                            ? previous.filter(id => id !== file.attachmentId)
                            : [...previous, file.attachmentId])
                          setRequestId(null)
                          setFieldErrors(previous => ({ ...previous, attachmentIds: undefined }))
                        }}>{removed ? '삭제 취소' : '첨부 삭제'}</button>
                      </li>
                    )
                  })}
                </ul>
                {fieldErrors.attachmentIds && <small role="alert">{fieldErrors.attachmentIds}</small>}
              </div>
            )}
            <div className="field">
              <input id={`${prefix}attachments`} type="file" multiple
                className="career-attachment-input"
                aria-describedby={`${prefix}attachment-limits`}
                accept={sourceType === 'REFERENCE' ? 'image/jpeg,image/png,application/pdf'
                  : 'image/jpeg,image/png,image/webp,application/pdf'}
                onChange={event => {
                  const selected = Array.from(event.target.files)
                  setFiles(previous => [...previous, ...selected])
                  setRequestId(null)
                  setFieldErrors(previous => ({ ...previous, attachments: undefined }))
                  event.target.value = ''
                }} />
              <div className="career-attachment-picker">
                <label htmlFor={`${prefix}attachments`}>파일 선택</label>
                <small id={`${prefix}attachment-limits`}>{sourceType === 'REFERENCE' ? 'JPEG, PNG, PDF' : 'JPEG, PNG, WebP, PDF'} · 파일당 20MiB, 첨부 합계 100MiB</small>
              </div>
              {fieldErrors.attachments && <small className="error" role="alert">{fieldErrors.attachments}</small>}
              {files.length > 0 && (
                <ul className="attachment-list">
                  {files.map((file, index) => (
                    <li key={`${index}-${file.name}`}>
                      {file.name}{' '}
                      <button type="button" onClick={() => {
                        setFiles(previous => previous.filter((_, position) => position !== index))
                        setRequestId(null)
                        setFieldErrors(previous => ({ ...previous, attachments: undefined }))
                      }}>선택 해제</button>
                    </li>
                  ))}
                </ul>
              )}
            </div>
          </div>}
        </fieldset>
        <div className="career-editor-actions">
          <button className="button-muted button-large" type="button" disabled={submitting} onClick={onList}>{edit ? '수정 취소' : '등록 취소'}</button>
          <button className="button-large" type="submit" disabled={submitting}>{submitting ? '저장 중…' : edit ? isGuide ? '공유 원본 저장' : '수정 저장' : '소스 등록'}</button>
          {edit?.sourceType === 'GUIDE' && isGuide && <button className="button-large" type="submit" value="copy" disabled={submitting}>새 가이드로 복사</button>}
        </div>
      </form>}
    </main>
  )
}


function SourceEditor({ embedded, sourceId, onList, onSaved, notify }) {
  const [result, setResult] = useState(null)
  const [retry, setRetry] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    apiFetch(`/api/sources/${sourceId}`, { signal: controller.signal, cache: 'no-store' })
      .then(async response => {
        if (controller.signal.aborted) return
        if (response.status === 404) {
          notify('error', '소스를 찾을 수 없어요.')
          setResult({ missing: true })
          return
        }
        if (!response.ok) throw new Error('Source edit load failed')
        const payload = await response.json()
        if (!payload.response || payload.error !== null) throw new Error('Invalid edit response')
        if (!controller.signal.aborted) setResult({ edit: payload.response })
      })
      .catch(() => {
        if (controller.signal.aborted) return
        setResult({ failed: true })
        notify('error', '수정할 소스를 불러오지 못했어요.')
      })
    return () => controller.abort()
  }, [sourceId, retry, notify])

  if (result?.edit) return <SourceForm embedded={embedded} edit={result.edit} onList={onList} onSaved={onSaved} notify={notify} />

  return (
    <main className="registration">
      <header className="editor-heading">
        <button className="career-editor-back" type="button" onClick={onList}>{embedded ? '닫기' : '← 소스 목록'}</button>
        <h1>소스 수정</h1>
      </header>
      {result?.failed && (
        <PageState kind="error" title="소스를 불러오지 못했어요.">
          <button type="button" onClick={() => { setResult(null); setRetry(value => value + 1) }}>다시 시도</button>
        </PageState>
      )}
      {!result && <PageState kind="loading" title="소스를 불러오는 중이에요." />}
    </main>
  )
}

function DeleteConfirmation({ targetLabel, title, deleting, error, onCancel, onDelete }) {
  const dialog = useRef(null)

  useEffect(() => {
    const confirmation = dialog.current
    confirmation.showModal()
    return () => confirmation.close()
  }, [])

  return (
    <div className="career-library" style={{ display: 'contents' }}>
      <dialog ref={dialog} className="confirmation-dialog" aria-labelledby="delete-confirmation-title" onCancel={event => {
        event.preventDefault()
        onCancel()
      }}>
        <h2 id="delete-confirmation-title">‘{title}’ {targetLabel} 삭제할까요?</h2>
        {error && <p className="template-field-error" role="alert">{error}</p>}
        <div className="confirmation-actions">
          <button type="button" disabled={deleting} onClick={onCancel}>취소</button>
          <button className="button-danger" type="button" disabled={deleting} onClick={onDelete}>{deleting ? '삭제 중…' : '삭제'}</button>
        </div>
      </dialog>
    </div>
  )
}

function LeaveConfirmation({ onCancel, onLeave }) {
  const dialog = useRef(null)
  useLayoutEffect(() => {
    const element = dialog.current
    element.showModal()
    return () => element.close()
  }, [])

  return (
    <dialog ref={dialog} className="confirmation-dialog" aria-labelledby="leave-title"
      onCancel={event => { event.preventDefault(); onCancel() }}>
      <h2 id="leave-title">작성한 내용을 아직 저장하지 않았어요.</h2>
      <div className="confirmation-actions">
        <button type="button" className="button-primary" onClick={onCancel}>계속 작업</button>
        <button type="button" className="button-danger" onClick={onLeave}>나가기</button>
      </div>
    </dialog>
  )
}

export default function App() {
  const session = useContext(SessionContext)
  const workspace = useWorkspaceNavigation(session.user.user_id)
  const { location, navigate, back, leave } = workspace
  const { screen, tab, id } = location
  const documentOpen = documentsEnabled && screen === 'document'
  const [templateDraft, setTemplateDraft] = useState(null)
  const [guideChange, setGuideChange] = useState(null)
  const activeLocation = useRef(location)
  useLayoutEffect(() => {
    activeLocation.current = location
    return () => { activeLocation.current = null }
  }, [location])

  useEffect(() => {
    if (!documentsEnabled) return
    function onGuideChange({ detail, type }) {
      if (!Number.isSafeInteger(detail?.sourceId) || !Array.isArray(detail.referenceIds)) return
      setGuideChange({ ...detail, review: type === 'catchup:guide-review' })
    }
    window.addEventListener('catchup:guide-saved', onGuideChange)
    window.addEventListener('catchup:guide-review', onGuideChange)
    return () => {
      window.removeEventListener('catchup:guide-saved', onGuideChange)
      window.removeEventListener('catchup:guide-review', onGuideChange)
    }
  }, [])

  function applyDocumentTemplate(template) {
    if (activeLocation.current !== location) return
    const documentSessionId = crypto.randomUUID()
    setTemplateDraft({ documentSessionId, template })
    navigate({ screen: 'document', tab: 'guides', id: null, documentSessionId })
  }
  const editingId = screen === 'source-edit' ? id : null
  const detailId = screen === 'source-detail' ? id : null
  const showTemplateEditor = screen === 'template-new'
  const templateId = screen === 'template-edit' ? id : null
  const guideEditor = screen === 'guide'
  const showGuideList = tab === 'guides'
  const [review, setReview] = useState(null)
  const [guideToDelete, setGuideToDelete] = useState(null)
  const [guideDeletePending, setGuideDeletePending] = useState(false)
  const [guideDeleteError, setGuideDeleteError] = useState('')
  const [guideListRevision, setGuideListRevision] = useState(0)
  const guideDeleteInFlight = useRef(false)
  const [templateListRevision, setTemplateListRevision] = useState(0)
  const [templateToDelete, setTemplateToDelete] = useState(null)
  const [deletingTemplate, setDeletingTemplate] = useState(false)
  const [templateDeleteError, setTemplateDeleteError] = useState('')
  const templateDeleteRequest = useRef(false)
  const templateDeleteFocus = useRef(null)
  const templateListHeading = useRef(null)
  const templateTrigger = useRef(null)
  const detailTrigger = useRef(null)
  const guideTrigger = useRef(null)
  const [toasts, setToasts] = useState(() => session?.initialToast ? [session.initialToast] : [])

  const notify = useCallback((kind, text, jobId) => {
    const toast = { id: crypto.randomUUID(), kind, text, jobId }
    setToasts(current => current.some(item => jobId ? item.jobId === jobId : item.kind === kind && item.text === text)
      ? current
      : [...current, toast])
  }, [])

  const [generationFeed] = useState(() => createGenerationFeed(notify))
  const guideDetailOpen = guideEditor && id != null
  useLayoutEffect(() => {
    if (!guideDetailOpen && !documentsEnabled) return generationFeed.connect()
  }, [generationFeed, guideDetailOpen])

  const dismissToast = useCallback(id => {
    setToasts(current => current.filter(toast => toast.id !== id))
  }, [])

  useEffect(() => {
    if (detailId === null) detailTrigger.current?.focus()
  }, [detailId])

  useEffect(() => {
    if (templateId === null) templateTrigger.current?.focus()
  }, [templateId])

  useEffect(() => {
    if (!guideEditor) guideTrigger.current?.focus()
  }, [guideEditor])

  useEffect(() => {
    if (!templateToDelete) {
      templateDeleteFocus.current?.focus()
      templateDeleteFocus.current = null
    }
  }, [templateToDelete])

  function requestTemplateDeletion(selectedTemplateId, title, trigger) {
    templateDeleteFocus.current = trigger
    setTemplateDeleteError('')
    setTemplateToDelete({ id: selectedTemplateId, title })
  }

  function cancelTemplateDeletion() {
    if (!templateDeleteRequest.current) setTemplateToDelete(null)
  }

  async function deleteTemplate() {
    if (!templateToDelete || templateDeleteRequest.current) return

    const fallbackMessage = '템플릿을 삭제하지 못했어요. 다시 시도해 주세요.'
    templateDeleteRequest.current = true
    setDeletingTemplate(true)
    setTemplateDeleteError('')
    try {
      const response = await apiFetch(`/api/templates/${templateToDelete.id}`, { method: 'DELETE' })
      const body = await response.json()
      if (response.status !== 200 || body?.error !== null || body.response !== null) {
        setTemplateDeleteError(body?.error_message || fallbackMessage)
        return
      }

      if (templateId === templateToDelete.id) {
        templateTrigger.current = null
        navigate({ screen: 'list', id: null }, true)
      }
      templateDeleteFocus.current = templateListHeading.current
      setTemplateListRevision(revision => revision + 1)
      setTemplateToDelete(null)
      notify('success', '템플릿을 삭제했어요.')
    } catch {
      setTemplateDeleteError(fallbackMessage)
    } finally {
      templateDeleteRequest.current = false
      setDeletingTemplate(false)
    }
  }

  function openTemplate(selectedTemplateId, trigger) {
    templateTrigger.current = trigger
    navigate({ screen: 'template-edit', id: selectedTemplateId })
  }

  function openDetail(sourceId, trigger) {
    detailTrigger.current = trigger
    navigate({ screen: 'source-detail', id: sourceId })
  }

  function requestGuideDeletion(id, title) {
    setGuideDeleteError('')
    setGuideToDelete({ id, title })
  }

  async function confirmGuideDeletion() {
    if (!guideToDelete || guideDeleteInFlight.current) return
    guideDeleteInFlight.current = true
    setGuideDeletePending(true)
    setGuideDeleteError('')
    try {
      await deleteGuide(guideToDelete.id)
      guideTrigger.current = null
      if (guideEditor) navigate({ screen: 'list', tab: 'guides', id: null }, true)
      setGuideListRevision(revision => revision + 1)
      setGuideToDelete(null)
      notify('success', '가이드를 삭제했어요.')
    } catch (error) {
      setGuideDeleteError(error.message)
    } finally {
      guideDeleteInFlight.current = false
      setGuideDeletePending(false)
    }
  }

  function showSavedSource(sourceId) {
    navigate({ screen: 'source-detail', id: sourceId }, true)
  }

  function showSavedTemplate(id) {
    navigate({ screen: 'template-edit', id }, true)
    setTemplateListRevision(revision => revision + 1)
  }

  function handleJobAccepted(jobId, title) {
    generationFeed.accept(jobId, title)
    navigate({ screen: 'list', tab: 'guides', id: null }, true)
    notify('success', 'AI가 작업물을 생성하고 있어요.')
  }

  function openGuide(guideId, trigger, plan) {
    setReview(plan ? { guideId, plan } : null)
    if (trigger) guideTrigger.current = trigger
    navigate({ screen: 'guide', id: guideId }, guideEditor)
  }

  return (
    <WorkspaceContext.Provider value={workspace}>
      {workspace.pendingDelta !== null && (
        <LeaveConfirmation onCancel={workspace.cancel} onLeave={() => leave(workspace.pendingDelta)} />
      )}
      <div className="toast-stack" aria-label="알림">
        {toasts.slice(0, 3).map(toast => <ToastBar key={toast.id} {...toast} onDismiss={dismissToast} />)}
      </div>
      {documentOpen ? (
        <DocumentWorkspace key={location.documentSessionId ?? id ?? 'new'} documentId={id} accountId={session.user.user_id}
          guideChange={guideChange} dismissGuide={() => setGuideChange(null)}
          template={templateDraft?.documentSessionId === location.documentSessionId ? templateDraft?.template : null}
          SourceForm={SourceForm} SourceEditor={SourceEditor} notify={notify} />
      ) : screen === 'source-new' ? (
        <div className="career-library career-editor">
          <CareerLibraryHeader />
          <SourceForm onSaved={showSavedSource} onList={back} notify={notify} />
        </div>
      ) : editingId ? (
        <div className="career-library career-editor">
          <CareerLibraryHeader />
          <SourceEditor key={editingId} sourceId={editingId}
            onList={back}
            onSaved={showSavedSource} notify={notify} />
        </div>
      ) : (
        <div hidden={detailId !== null || showTemplateEditor || templateId !== null || guideEditor}>
          <SourceList generationFeed={generationFeed} onOpenGuide={openGuide} guideDetailOpen={guideDetailOpen}
            documentTemplates={documentsEnabled && tab === 'templates' && <DocumentTemplates onApply={applyDocumentTemplate} />}
            notify={notify} onDetail={openDetail} templateEditorOpen={showTemplateEditor}
            onEdit={sourceId => navigate({ screen: 'source-edit', id: sourceId })}
            onRegister={() => navigate({ screen: 'source-new' })} onCreateTemplate={() => navigate({ screen: 'template-new' })}
            guideList={showGuideList && (documentsEnabled ? <DocumentList /> :
              <GuideList revision={guideListRevision} onRequestDelete={requestGuideDeletion}
                active={!guideEditor} onOpenGuide={openGuide} />
            )}
            onOpenTemplate={openTemplate} templateListRevision={templateListRevision}
            onRequestTemplateDelete={requestTemplateDeletion} templateListHeading={templateListHeading} />
        </div>
      )}
      {detailId !== null && (
        <SourceDetail key={detailId} sourceId={detailId} sourceTypes={sourceTypes} onList={back} />
      )}
      {guideEditor && (
        <GuideEditor notify={notify} key={id ?? 'new'} guideId={id} sourceTypes={sourceTypes}
          reviewPlan={review?.guideId === id ? review.plan : null} onReviewClosed={() => setReview(null)}
          onJobAccepted={handleJobAccepted} onRequestDelete={requestGuideDeletion} onOpenGuide={openGuide} onBack={back} />
      )}
      {(showTemplateEditor || templateId !== null) && (
        <TemplateEditor key={templateListRevision} templateId={templateId} notify={notify}
          onBack={back} onSaved={showSavedTemplate} onRequestDelete={requestTemplateDeletion} />
      )}
      {guideToDelete && (
        <DeleteConfirmation targetLabel="가이드를" title={guideToDelete.title} deleting={guideDeletePending}
          error={guideDeleteError} onCancel={() => {
            if (!guideDeleteInFlight.current) setGuideToDelete(null)
          }} onDelete={confirmGuideDeletion} />
      )}
      {templateToDelete && (
        <DeleteConfirmation targetLabel="템플릿을" title={templateToDelete.title} deleting={deletingTemplate}
          error={templateDeleteError} onCancel={cancelTemplateDeletion} onDelete={deleteTemplate} />
      )}
    </WorkspaceContext.Provider>
  )
}

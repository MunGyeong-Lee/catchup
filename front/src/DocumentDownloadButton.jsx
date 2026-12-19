import { lazy, Suspense, useEffect, useRef, useState } from 'react'
import { SectionMessage } from './UiFeedback.jsx'
import {
  documentDownloadFailureMessage,
  documentDownloadFormats,
  fetchDocumentDownload,
  saveDocumentDownload,
} from './documentDownloadRequests.js'
import './DocumentDownloadButton.css'

const DocumentPreview = lazy(() => import('./DocumentPreview.jsx'))

function PreviewDialog({ file, currentPage, onPageChange, onClose, children }) {
  const dialog = useRef(null)
  const viewer = useRef(null)
  const [fullScreen, setFullScreen] = useState(false)
  const [expanded, setExpanded] = useState(false)
  useEffect(() => {
    const element = dialog.current
    const sync = () => setFullScreen(document.fullscreenElement === viewer.current)
    document.addEventListener('fullscreenchange', sync)
    element.showModal()
    return () => {
      document.removeEventListener('fullscreenchange', sync)
      element.close()
    }
  }, [])

  async function toggleFullScreen() {
    if (fullScreen) await document.exitFullscreen()
    else if (!document.fullscreenEnabled || expanded) setExpanded(!expanded)
    else {
      try {
        await viewer.current.requestFullscreen()
      } catch {
        setExpanded(true)
      }
    }
  }

  return (
    <dialog className={`export-dialog${expanded ? ' is-expanded' : ''}`} ref={dialog}
      aria-labelledby="export-heading" onCancel={event => { event.preventDefault(); onClose() }}>
      <div className="export-window" ref={viewer}>
        <div className="export-heading">
          <h2 id="export-heading">완성본 미리보기</h2>
          <button type="button" onClick={toggleFullScreen}>{fullScreen || expanded ? '전체 화면 종료' : '전체 화면'}</button>
          <button type="button" onClick={onClose}>편집으로 돌아가기</button>
        </div>
        <Suspense fallback={<SectionMessage>미리보기를 불러오고 있어요.</SectionMessage>}>
          <DocumentPreview file={file} currentPage={currentPage} onPageChange={onPageChange} />
        </Suspense>
        {children}
      </div>
    </dialog>
  )
}

function DocumentDownloadControls({ documentId, title, pages, pageNumber, bodyEdits, designs, dirty, disabled,
  activeId, paragraphMode, beforeDownload, onEditBlock }) {
  const [format, setFormat] = useState('PDF')
  const [dpi, setDpi] = useState(150)
  const [filename, setFilename] = useState(null)
  const [range, setRange] = useState('all')
  const [selectedPages, setSelectedPages] = useState([])
  const [pending, setPending] = useState(null)
  const [error, setError] = useState(null)
  const [preview, setPreview] = useState(null)
  const [previewPage, setPreviewPage] = useState(1)
  const activeDownload = useRef(null)

  useEffect(() => () => activeDownload.current?.abort(), [])

  // Cover letter paragraphs may spill onto additional PDF sheets. The API selects original template pages.
  const currentPage = preview && !paragraphMode ? previewPage : pageNumber
  const filePages = range === 'current' ? [currentPage] : range === 'custom' ? selectedPages : undefined
  const blocked = disabled || !!pending
  // A failed direct download describes the saved snapshot. Any body edit invalidates that report.
  const showFailure = error?.activeId === activeId && error?.pageNumber === pageNumber && !Object.keys(bodyEdits).length
  const overflow = showFailure && error?.overflow?.length ? error.overflow : preview?.overflow ?? []
  const overflowing = overflow.some(item => !filePages || filePages.includes(item.page))
  const emptyRange = filePages?.length === 0

  function closePreview() {
    setPreview(null)
    setError(null)
  }

  async function requestFile(isPreview) {
    if (blocked || activeDownload.current) return
    const controller = new AbortController()
    activeDownload.current = controller
    setPending(isPreview ? 'preview' : 'download')
    setError(null)
    try {
      const options = isPreview ? { preview: true, bodies: Object.values(bodyEdits), designs } : {
        pages: filePages, filename: filename?.trim() || undefined, dpi: format === 'JPG' ? dpi : undefined,
      }
      const file = await fetchDocumentDownload(documentId, isPreview ? 'PDF' : format,
        controller.signal, isPreview ? null : beforeDownload, options)
      if (!file || controller.signal.aborted) return
      if (isPreview) {
        setPreviewPage(pageNumber)
        setPreview(file)
      } else {
        try {
          saveDocumentDownload(file)
        } catch {
          setError(new Error(documentDownloadFailureMessage))
        }
      }
    } catch (failure) {
      if (!controller.signal.aborted) {
        setError({ message: failure.message, overflow: failure.overflow, activeId, pageNumber })
      }
    } finally {
      activeDownload.current = null
      if (!controller.signal.aborted) setPending(null)
    }
  }

  const controls = (
    <div className="document-download ui-panel">
      {overflow.length > 0 && (
        <SectionMessage kind="warning">
          <p>블록을 벗어난 내용은 미리보기에서 잘려 보여요. 해당 페이지를 내려받으려면 내용을 줄여 주세요.</p>
          {overflow.map(({ page, block, excess }) => {
            const name = pages[page - 1]?.blocks?.find(item => item.id === block)?.title
            return (
              <button key={`${page}-${block}`} type="button" disabled={blocked}
                onClick={() => { closePreview(); onEditBlock(page, block) }}>
                {page}페이지 · {name || `블록 ${block}`} · {Math.ceil(excess * 10) / 10}pt 초과 · 수정하기
              </button>
            )
          })}
        </SectionMessage>
      )}
      <label className="field export-filename">
        파일명
        <input maxLength={60} value={filename ?? title} disabled={blocked} onChange={event => setFilename(event.target.value)}
          placeholder={title} onKeyDown={event => { if (event.key === 'Enter') event.preventDefault() }} />
      </label>
      <label className="field">
        다운로드 형식
        <select value={format} disabled={blocked} onChange={event => {
          setFormat(event.target.value)
          setError(null)
        }}>
          {documentDownloadFormats.map(option => <option key={option}>{option}</option>)}
        </select>
      </label>
      {format === 'JPG' && (
        <label className="field">해상도
          <select value={dpi} disabled={blocked} onChange={event => setDpi(Number(event.target.value))}>
            <option value="150">150 DPI</option>
            <option value="300">300 DPI</option>
          </select>
        </label>
      )}
      <label className="field">페이지 범위
        <select value={range} disabled={blocked} onChange={event => {
          setRange(event.target.value)
          setError(null)
        }}>
          <option value="all">전체 페이지</option>
          <option value="current">{paragraphMode ? '편집 중인 원본' : '현재 페이지'} ({currentPage})</option>
          <option value="custom">직접 선택</option>
        </select>
      </label>
      {!preview && <button type="button" disabled={blocked} onClick={() => requestFile(true)}>완성본 미리보기</button>}
      <button type="button" className="button-primary"
        disabled={blocked || emptyRange || (!!preview && overflowing)} onClick={() => requestFile(false)}>
        내려받기
      </button>
      {range === 'custom' && (
        <fieldset className="export-pages" disabled={blocked}>
          <legend>내려받을 페이지를 선택해 주세요.</legend>
          {pages.map((_, index) => {
            const number = index + 1
            return (
              <label key={number} className="checkbox">
                <input type="checkbox" checked={selectedPages.includes(number)}
                  onChange={event => {
                    setError(null)
                    setSelectedPages(event.target.checked
                      ? [...selectedPages, number].sort((first, second) => first - second)
                      : selectedPages.filter(item => item !== number))
                  }} />
                {number}페이지
              </label>
            )
          })}
        </fieldset>
      )}
      {paragraphMode && <p>페이지 범위는 원본 문항 기준이에요. 긴 문항은 PDF에서 여러 장으로 이어질 수 있어요.</p>}
      {dirty && <p>미리보기에는 편집 중인 본문과 배치가 반영돼요. 내려받을 때 변경 내용을 먼저 저장해요.</p>}
      {format === 'DOCX' && <p>Word 사용 환경에 따라 줄바꿈, 배치와 디자인이 달라질 수 있어요.</p>}
      {format === 'JPG' && (filePages ?? pages).length > 1 && <p>여러 페이지는 ZIP 파일로 내려받아요.</p>}
      {pending && <SectionMessage>{pending === 'preview' ? '미리보기를 만들고 있어요.' : '문서를 내려받고 있어요.'}</SectionMessage>}
      {error && !error.overflow?.length && <SectionMessage kind="danger">{error.message}</SectionMessage>}
    </div>
  )

  return preview ? (
    <PreviewDialog file={preview} currentPage={previewPage} onPageChange={setPreviewPage} onClose={closePreview}>
      {controls}
    </PreviewDialog>
  ) : controls
}

export default function DocumentDownloadButton(props) {
  return <DocumentDownloadControls key={props.documentId} {...props} />
}

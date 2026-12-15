import { useEffect, useRef, useState } from 'react'
import { SectionMessage } from './UiFeedback.jsx'
import {
  documentDownloadFailureMessage,
  documentDownloadFormats,
  fetchDocumentDownload,
  saveDocumentDownload,
} from './documentDownloadRequests.js'

function DocumentDownloadControls({ documentId, disabled, beforeDownload }) {
  const [format, setFormat] = useState('PDF')
  const [downloading, setDownloading] = useState(false)
  const [error, setError] = useState(null)
  const activeDownload = useRef(null)

  useEffect(() => () => activeDownload.current?.abort(), [])

  async function download() {
    if (disabled || activeDownload.current) return
    const controller = new AbortController()
    activeDownload.current = controller
    setDownloading(true)
    setError(null)

    try {
      const file = await fetchDocumentDownload(documentId, format, controller.signal, beforeDownload)
      if (!file || controller.signal.aborted) return
      try {
        saveDocumentDownload(file)
      } catch {
        setError(documentDownloadFailureMessage)
      }
    } catch (error) {
      if (!controller.signal.aborted) setError(error.message)
    } finally {
      activeDownload.current = null
      if (!controller.signal.aborted) setDownloading(false)
    }
  }

  return (
    <div className="document-download ui-panel">
      <label className="field">
        다운로드 형식
        <select value={format} disabled={disabled || downloading} onChange={event => {
          setFormat(event.target.value)
          setError(null)
        }}>
          {documentDownloadFormats.map(option => <option key={option}>{option}</option>)}
        </select>
      </label>
      <button type="button" disabled={disabled || downloading} onClick={download}>
        {error ? '다시 시도' : '내려받기'}
      </button>
      {downloading && <SectionMessage>문서를 내려받고 있어요.</SectionMessage>}
      {error && <SectionMessage kind="danger">{error}</SectionMessage>}
    </div>
  )
}

export default function DocumentDownloadButton({ documentId, disabled, beforeDownload }) {
  return <DocumentDownloadControls key={documentId} documentId={documentId}
    disabled={disabled} beforeDownload={beforeDownload} />
}

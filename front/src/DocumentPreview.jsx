import { useEffect, useRef, useState } from 'react'
import { getDocument, GlobalWorkerOptions } from 'pdfjs-dist'
import workerUrl from 'pdfjs-dist/build/pdf.worker.min.mjs?url'
import { SectionMessage } from './UiFeedback.jsx'

GlobalWorkerOptions.workerSrc = workerUrl

function PageCanvas({ pdf, pageNumber, zoom = 1, thumbnail = false, onFailure }) {
  const canvas = useRef(null)
  useEffect(() => {
    const element = canvas.current
    const frame = element.parentElement
    let disposed = false
    let renderTask
    let resizeObserver

    async function render() {
      const page = await pdf.getPage(pageNumber)
      if (disposed) return
      const naturalWidth = page.getViewport({ scale: 1 }).width
      let lastWidth
      function draw() {
        const width = Math.floor(frame.clientWidth * zoom)
        if (!width || lastWidth === width) return
        lastWidth = width
        renderTask?.cancel()
        const pixelWidth = Math.min(width * window.devicePixelRatio, 3200)
        const viewport = page.getViewport({ scale: pixelWidth / naturalWidth })
        element.width = Math.ceil(viewport.width)
        element.height = Math.ceil(viewport.height)
        element.style.width = width + 'px'
        renderTask = page.render({ canvas: element, viewport })
        renderTask.promise.catch(error => {
          if (!disposed && error.name !== 'RenderingCancelledException') onFailure(true)
        })
      }
      resizeObserver = new ResizeObserver(draw)
      resizeObserver.observe(frame)
      draw()
    }
    render().catch(() => { if (!disposed) onFailure(true) })
    return () => {
      disposed = true
      resizeObserver?.disconnect()
      renderTask?.cancel()
    }
  }, [pdf, pageNumber, zoom, onFailure])

  return <canvas ref={canvas} aria-hidden={thumbnail || undefined}
    aria-label={thumbnail ? undefined : `${pageNumber}페이지 미리보기`} />
}

export default function DocumentPreview({ file, currentPage, onPageChange }) {
  const [pdf, setPdf] = useState(null)
  const [failed, setFailed] = useState(false)
  const [zoom, setZoom] = useState(1)
  const activeThumbnail = useRef(null)
  const paper = useRef(null)
  useEffect(() => {
    let disposed = false
    let loadingTask
    async function load() {
      const data = await file.blob.arrayBuffer()
      if (disposed) return
      loadingTask = getDocument({ data })
      const result = await loadingTask.promise
      if (!disposed) setPdf(result)
    }
    load().catch(() => { if (!disposed) setFailed(true) })
    return () => {
      disposed = true
      loadingTask?.destroy()
    }
  }, [file])
  useEffect(() => {
    activeThumbnail.current?.scrollIntoView({ block: 'nearest', inline: 'nearest' })
    paper.current?.scrollTo(0, 0)
  }, [currentPage, pdf])

  if (failed) return <SectionMessage kind="danger">미리보기를 표시하지 못했어요. PDF를 내려받아 확인해 주세요.</SectionMessage>
  if (!pdf) return <SectionMessage>PDF를 불러오고 있어요.</SectionMessage>

  return (
    <div className="export-viewer">
      <div className="export-tools">
        <div role="group" aria-label="페이지 이동">
          <button type="button" aria-label="이전 페이지" disabled={currentPage === 1}
            onClick={() => onPageChange(currentPage - 1)}>‹</button>
          <span aria-live="polite">{currentPage} / {pdf.numPages}</span>
          <button type="button" aria-label="다음 페이지" disabled={currentPage === pdf.numPages}
            onClick={() => onPageChange(currentPage + 1)}>›</button>
        </div>
        <div role="group" aria-label="배율">
          <button type="button" aria-label="축소" disabled={zoom <= 0.5} onClick={() => setZoom(zoom - 0.25)}>−</button>
          <span>{zoom * 100}%</span>
          <button type="button" aria-label="확대" disabled={zoom >= 3} onClick={() => setZoom(zoom + 0.25)}>+</button>
          <button type="button" onClick={() => setZoom(1)}>너비 맞춤</button>
        </div>
      </div>
      <nav className="export-thumbnails" aria-label="페이지 썸네일">
        {Array.from({ length: pdf.numPages }, (_, index) => {
          const pageNumber = index + 1
          const selected = currentPage === pageNumber
          return (
            <button key={pageNumber} type="button" ref={selected ? activeThumbnail : null}
              aria-label={`${pageNumber}페이지로 이동`} aria-current={selected ? 'page' : undefined}
              onClick={() => onPageChange(pageNumber)}>
              <span><PageCanvas pdf={pdf} pageNumber={pageNumber} thumbnail onFailure={setFailed} /></span>
              {pageNumber}
            </button>
          )
        })}
      </nav>
      <div className="export-paper" ref={paper}>
        <PageCanvas key={currentPage} pdf={pdf} pageNumber={currentPage} zoom={zoom} onFailure={setFailed} />
      </div>
    </div>
  )
}

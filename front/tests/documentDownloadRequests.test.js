import assert from 'node:assert/strict'
import { test } from 'node:test'
import {
  documentDownloadFailureMessage,
  fetchDocumentDownload,
  saveDocumentDownload,
} from '../src/documentDownloadRequests.js'

const docxContentType = 'application/vnd.openxmlformats-officedocument.wordprocessingml.document'

for (const [format, contentType, disposition, filename] of [
  ['PDF', 'application/pdf', 'attachment; filename="resume.pdf"; filename*=UTF-8\'ko\'%EC%9D%B4%EB%A0%A5%EC%84%9C.pdf', '이력서.pdf'],
  ['DOCX', docxContentType, 'attachment; filename="Career; 2026.docx"', 'Career; 2026.docx'],
  ['JPG', 'image/jpeg', 'attachment; filename="page.jpeg"', 'page.jpeg'],
  ['JPG', 'application/zip', 'attachment; filename="pages.jpg"', 'pages.zip'],
  ['JPG', 'application/zip', null, 'document.zip'],
  ['PDF', 'application/pdf', 'attachment; filename="fallback.pdf"; filename*=UTF-8\'\'%FF', 'fallback.pdf'],
  ['PDF', 'application/pdf', 'attachment; filename*=UTF-8\'\'..%2FCON%E2%80%AE.exe', 'CON_.pdf'],
  ['PDF', 'application/pdf', 'attachment; filename="..\\CON.exe"', '_CON.pdf'],
]) {
  test(`requests ${format} and saves ${filename}`, async ({ mock }) => {
    const bytes = Uint8Array.of(0, 128, 255)
    const headers = { 'Content-Type': contentType }
    if (disposition) headers['Content-Disposition'] = disposition
    const fetch = mock.method(globalThis, 'fetch', async () => new Response(bytes, { headers }))
    const { signal } = new AbortController()
    const download = await fetchDocumentDownload('9223372036854775807', format, signal)
    assert.deepEqual(fetch.mock.calls[0].arguments, [
      `/api/documents/9223372036854775807/download?format=${format}`, { signal, cache: 'no-store' },
    ])
    assert.equal(download.filename, filename)
    assert.equal(download.blob.type, contentType)
    assert.deepEqual(new Uint8Array(await download.blob.arrayBuffer()), bytes)
  })
}

test('surfaces common JSON errors and permits a fresh request after failure', async ({ mock }) => {
  const fetch = mock.method(globalThis, 'fetch', async () => Response.json({
    error: 'GUID_NOT_FOUND', error_message: '문서를 찾을 수 없어요.', response: null,
  }, { status: 404 }))
  await assert.rejects(fetchDocumentDownload(42, 'PDF'), {
    message: '문서를 찾을 수 없어요.', code: 'GUID_NOT_FOUND',
  })

  fetch.mock.mockImplementation(async () => new Response('file', { headers: { 'Content-Type': 'application/pdf' } }))
  assert.equal((await fetchDocumentDownload(42, 'PDF')).filename, 'document.pdf')
  assert.equal(fetch.mock.callCount(), 2)
})

test('reports a generic error for network, invalid error body and unexpected success type', async ({ mock }) => {
  const fetch = mock.method(globalThis, 'fetch', async () => { throw new TypeError('Network error') })
  await assert.rejects(fetchDocumentDownload(42, 'PDF'), { message: documentDownloadFailureMessage })
  fetch.mock.mockImplementation(async () => new Response('<html>', { status: 502 }))
  await assert.rejects(fetchDocumentDownload(42, 'PDF'), { message: documentDownloadFailureMessage })
  fetch.mock.mockImplementation(async () => Response.json({ response: null }))
  await assert.rejects(fetchDocumentDownload(42, 'PDF'), { message: documentDownloadFailureMessage })
})

for (const clickFails of [false, true]) {
  test(`removes the link and later revokes the URL when clicking ${clickFails ? 'fails' : 'succeeds'}`, ({ mock }) => {
    const originalDocument = Object.getOwnPropertyDescriptor(globalThis, 'document')
    const link = { click: mock.fn(() => { if (clickFails) throw new Error('click failed') }), remove: mock.fn() }
    const append = mock.fn()
    const create = mock.method(URL, 'createObjectURL', () => 'blob:download')
    const revoke = mock.method(URL, 'revokeObjectURL', () => {})
    const blob = new Blob(['bytes'])
    mock.timers.enable({ apis: ['setTimeout'] })
    Object.defineProperty(globalThis, 'document', {
      configurable: true, value: { createElement: () => link, body: { append } },
    })
    try {
      const save = () => saveDocumentDownload({ blob, filename: 'file.pdf' })
      if (clickFails) assert.throws(save, /click failed/)
      else save()
      assert.deepEqual(create.mock.calls[0].arguments, [blob])
      assert.deepEqual(append.mock.calls[0].arguments, [link])
      assert.equal(link.download, 'file.pdf')
      assert.equal(link.href, 'blob:download')
      assert.equal(link.click.mock.callCount(), 1)
      assert.equal(link.remove.mock.callCount(), 1)
      assert.equal(revoke.mock.callCount(), 0)
      mock.timers.tick(1000)
      assert.deepEqual(revoke.mock.calls[0].arguments, ['blob:download'])
    } finally {
      if (originalDocument) Object.defineProperty(globalThis, 'document', originalDocument)
      else delete globalThis.document
    }
  })
}

test('waits for the editor save and requests exactly one download only on success', async ({ mock }) => {
  const fetch = mock.method(globalThis, 'fetch', async () => new Response('pdf', {
    headers: { 'Content-Type': 'application/pdf' },
  }))
  const { signal } = new AbortController()
  assert.equal(await fetchDocumentDownload(7, 'PDF', signal, async () => false), null)
  const save = Promise.withResolvers()
  const download = fetchDocumentDownload(7, 'PDF', signal, () => save.promise)
  assert.equal(fetch.mock.callCount(), 0)
  save.resolve(true)
  assert.equal((await download).filename, 'document.pdf')
  assert.equal(fetch.mock.callCount(), 1)
})

test('leaving the editor during a save prevents the subsequent download', async ({ mock }) => {
  const fetch = mock.method(globalThis, 'fetch')
  const controller = new AbortController()
  const download = fetchDocumentDownload(7, 'PDF', controller.signal, async () => true)
  controller.abort()
  assert.equal(await download, null)
  assert.equal(fetch.mock.callCount(), 0)
})

test('POST preview passes only unsaved bodies without saving and reads overflow measurements', async ({ mock }) => {
  const bodies = [{ page_number: 2, block_id: 4, content: '편집 중인 본문' }]
  const overflow = [{ page: 2, block: 4, excess: 7.5 }]
  const fetch = mock.method(globalThis, 'fetch', async () => new Response('pdf', {
    headers: { 'Content-Type': 'application/pdf', 'X-Document-Overflow': JSON.stringify(overflow) },
  }))
  const file = await fetchDocumentDownload(45, 'PDF', undefined, null, { preview: true, bodies })
  const [path, options] = fetch.mock.calls[0].arguments
  assert.equal(path, '/api/documents/45/export')
  assert.equal(options.method, 'POST')
  assert.deepEqual(JSON.parse(options.body), { format: 'PDF', preview: true, bodies })
  assert.deepEqual(file.overflow, overflow)
})

test('download overflow preserves the edit target and common API message', async ({ mock }) => {
  const overflow = [{ page: 1, block: 7, excess: 10 }]
  mock.method(globalThis, 'fetch', async () => Response.json({
    error: 'DOCUMENT_EXPORT_OVERFLOW', error_message: '작성 영역을 초과했어요.', response: null,
  }, { status: 422, headers: { 'X-Document-Overflow': JSON.stringify(overflow) } }))
  await assert.rejects(fetchDocumentDownload(45, 'JPG', undefined, null, { pages: [1], dpi: 300 }), {
    code: 'DOCUMENT_EXPORT_OVERFLOW', message: '작성 영역을 초과했어요.', overflow,
  })
})

import test from 'node:test'
import assert from 'node:assert/strict'
import { downloadDocument, exportFormats } from './documentExport.js'

const saved = { documentId: 17, documentType: 'RESUME', revision: 3 }

test('only freeform offers PNG and invalid requests never reach fetch', async () => {
  for (const type of ['RESUME', 'CAREER_DESCRIPTION', 'PORTFOLIO']) {
    assert.deepEqual(exportFormats(type), ['PDF', 'PNG'])
  }
  assert.deepEqual(exportFormats('COVER_LETTER'), ['PDF'])
  for (const format of ['PNG', 'JPG', 'DOCX']) {
    await assert.rejects(downloadDocument({ ...saved, documentType: 'COVER_LETTER' }, format), /출력 형식/)
  }
})

test('uses saved revision and server packaging, preserves Korean filename', async t => {
  const names = []
  globalThis.document = { createElement: () => ({ click() { names.push(this.download) } }) }
  t.after(() => { delete globalThis.document })
  const request = t.mock.method(globalThis, 'fetch', async path => {
    assert.equal(path, '/api/documents/17/exports?revision=3&format=PNG')
    return new Response('bytes', { headers: {
      'Content-Type': 'application/zip',
      'Content-Disposition': "attachment; filename*=UTF-8''%ED%95%9C.zip",
    } })
  })
  await downloadDocument(saved, 'PNG')
  assert.deepEqual(names, ['한.zip'])
  request.mock.mockImplementation(async () => Response.json({ error: 'DOCUMENT_REVISION_CONFLICT' }, { status: 409 }))
  await assert.rejects(downloadDocument(saved, 'PDF'), { status: 409, code: 'DOCUMENT_REVISION_CONFLICT' })
  assert.equal(names.length, 1)
})

import assert from 'node:assert/strict'
import { after, test } from 'node:test'
import { fileURLToPath } from 'node:url'
import { build } from 'vite'
import browserGuard from '../../../tests/browserGuard.cjs'

if (browserGuard.mockBrowserUrl) {
  const browser = await browserGuard.launchMockBrowser()
  after(() => browser.close())
  await import('./operations.test.js')

  test('offline browser restores the selected block while preserving manual edits', async () => {
    const entry = fileURLToPath(new URL('./index.js', import.meta.url))
    const [bundle] = await build({
      configFile: false, envFile: false, logLevel: 'silent',
      build: { write: false, lib: { entry, name: 'operations', formats: ['iife'] } },
    })
    const page = await browser.newPage()
    await page.addScriptTag({ content: bundle.output[0].code })
    const result = await page.evaluate(() => {
      const pageId = '11111111-1111-4111-8111-111111111111'
      const blockId = '22222222-2222-4222-8222-222222222222'
      const otherId = '33333333-3333-4333-8333-333333333333'
      const block = { blockId, type: 'TEXT', x: 0, y: 0, width: 15, height: 10, text: '원본' }
      const content = { schemaVersion: 1, pages: [{ pageId, blocks: [block, { ...block, blockId: otherId }] }] }
      const ops = window.operations.createDocumentOperations({ sessionId: 'session', content })
      const request = ops.start('request', { pageId, blockId })
      ops.receive('started', request)
      ops.receive('edit_started', request)
      ops.receive('document_operation', { ...request,
        operation: { type: 'UPDATE_BLOCK', pageId, blockId, changes: { text: 'AI' } } })
      const manual = structuredClone(ops.snapshot().content)
      manual.pages[0].blocks[1].text = '직접'
      ops.edit(manual)
      const pending = ops.snapshot()
      ops.stop(request)
      const texts = document => document.pages[0].blocks.map(item => item.text)
      return [texts(pending.content), texts(pending.draftContent), texts(ops.snapshot().content),
        pending.saveBlocked, ops.snapshot().saveBlocked, ops.receive('completed', request)]
    })
    assert.deepEqual(result, [['AI', '직접'], ['원본', '직접'], ['원본', '직접'], true, false, false])
  })
}

const { test } = require('node:test')
const assert = require('node:assert/strict')
const { resolve } = require('node:path')
const { launchMockBrowser, mockBrowserUrl } = require('../../../tests/browserGuard.cjs')

// Bundle only the hook fixture in memory, without a dev server or project env files.
async function bundleDraftFixture() {
  const { build } = await import('vite')
  const entry = resolve(__dirname, 'draftFixture.js')
  const { output } = await build({
    root: resolve(__dirname, '../../..'),
    configFile: false,
    envDir: false,
    publicDir: false,
    plugins: [{
      name: 'draft-test',
      resolveId: id => id === entry ? entry : null,
      load: id => id === entry ? `
        import React from 'react'
        import Client from 'react-dom/client'
        import useDraft from './useDocumentDraft.js'
        import { createDraftStore } from './draftStore.js'
        window.draftFixture = { React, Client, useDraft, createDraftStore }
      ` : null,
    }],
    build: { write: false, rolldownOptions: { input: entry } },
  })
  return output.find(chunk => chunk.type === 'chunk' && chunk.isEntry).code
}

test('document recovery across reloads, AI boundaries and account changes', {
  skip: !mockBrowserUrl,
}, async t => {
  const browser = await launchMockBrowser()
  t.after(() => browser.close())
  const context = await browser.newContext()
  const page = await context.newPage()
  const fixtureCode = await bundleDraftFixture()
  await context.route(mockBrowserUrl + '/draftFixture.js', route =>
    route.fulfill({ contentType: 'text/javascript', body: fixtureCode }))
  await context.route(mockBrowserUrl + '/fixture', route => route.fulfill({
    contentType: 'text/html',
    body: '<div id="root"></div><script type="module" src="/draftFixture.js"></script>',
  }))
  await page.goto(mockBrowserUrl + '/fixture')
  await page.clock.install()
  async function mount(accountId = 1, documentId = null, sessionId = 1, tab = page) {
    await tab.evaluate(props => {
      const { useDraft, React, Client } = window.draftFixture
      const { createElement, StrictMode } = React
      const { createRoot } = Client
      window.rootView ??= createRoot(document.querySelector('#root'))
      window.Editor ??= function Editor(options) {
        window.draft = useDraft(options)
        return null
      }
      window.draft = null
      window.rootView.render(createElement(StrictMode, null, createElement(window.Editor, props)))
      const assetId = crypto.randomUUID()
      const png = Uint8Array.fromBase64('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=')
      const image = new File([png], 'local.png', { type: 'image/png' })
      window.snapshot = title => ({
        title, documentType: 'RESUME', content: {
          schemaVersion: 1,
          pages: [{ pageId: crypto.randomUUID(), blocks: [{
            blockId: crypto.randomUUID(), type: 'IMAGE', assetId, x: 0, y: 0, width: 10, height: 10,
          }] }],
        },
        images: { [assetId]: image }, chat: ['private'], undo: ['old'], pendingAI: 'partial',
      })
    }, { accountId, documentId, sessionId })
    await tab.waitForFunction(() => window.draft?.ready)
    return tab.evaluate(() => window.draft.recovery?.title)
  }

  assert.equal(await mount(), undefined)
  await page.evaluate(() => {
    const { createDraftStore } = window.draftFixture
    window.store = createDraftStore(1, null)
    const direct = window.snapshot('direct')
    window.draft.schedule(direct)
    direct.title = 'partial AI'
  })
  assert.equal(await page.evaluate(() => window.store.read()), undefined)
  await page.clock.fastForward(1100)
  await page.waitForFunction(async () => {
    const { createDraftStore } = window.draftFixture
    return (await createDraftStore(1, null).read())?.title === 'direct'
  })
  await page.reload()
  assert.equal(await mount(), 'direct')
  async function verifyRecovery() {
    assert.deepEqual(await page.evaluate(async () => {
      const { content, images, chat, undo, pendingAI } = window.draft.recovery
      const file = images[content.pages[0].blocks[0].assetId]
      const bitmap = await createImageBitmap(file)
      return [file.name, file.type, bitmap.width, bitmap.height, chat, undo, pendingAI]
    }), ['local.png', 'image/png', 1, 1, undefined, undefined, undefined])
  }
  await verifyRecovery()

  await page.evaluate(async () => {
    window.draft.dismissRecovery()
    window.draft.schedule(window.snapshot('before AI'))
    await window.draft.saveNow(window.snapshot('completed'))
  })
  await page.reload()
  assert.equal(await mount(), 'completed')
  assert.equal(await page.evaluate(async () => {
    window.draft.schedule(window.snapshot('unaccepted'))
    return window.draft.saveNow(window.snapshot('unaccepted'))
  }), false)
  await page.clock.fastForward(1100)
  await page.reload()
  assert.equal(await mount(), 'completed')
  await page.evaluate(() => window.draft.dismissRecovery())
  await page.evaluate(() => window.draft.saveNow({ ...window.snapshot('failed'), images: [() => {}] }))
  await page.waitForFunction(() => window.draft.error)
  await page.reload()
  assert.equal(await mount(), 'completed')
  await verifyRecovery()
  await page.evaluate(async () => {
    window.draft.dismissRecovery()
    await window.draft.saveNow(window.snapshot('rolled back'))
    window.oldDraft = window.draft
    window.oldDraft.schedule(window.snapshot('obsolete'))
  })
  assert.equal(await mount(2), undefined)
  await page.evaluate(() => window.oldDraft.saveNow(window.snapshot('late')))
  await page.clock.fastForward(1100)
  await page.evaluate(() => window.draft.saveNow(window.snapshot('other account')))
  assert.equal(await mount(1), 'rolled back')
  await page.evaluate(async () => {
    const stale = window.draft
    stale.schedule(window.snapshot('pending'))
    await stale.discard()
    await stale.saveNow(window.snapshot('late'))
  })
  assert.equal(await mount(1, null, 2), undefined)
  await page.evaluate(() => window.draft.saveNow(window.snapshot('new')))
  assert.equal(await mount(1, 5), undefined)
  await page.evaluate(async () => {
    await window.draft.saveNow(window.snapshot('existing'))
    await window.draft.logout()
    await window.draft.saveNow(window.snapshot('late'))
  })
  assert.equal(await mount(1), undefined)
  assert.equal(await mount(1, 5), undefined)
  assert.equal(await mount(2), 'other account')

  assert.equal(await mount(3), undefined)
  assert.equal(await page.evaluate(async () => {
    await window.draft.saveNow(window.snapshot('discarded'))
    const removed = window.draft.discard()
    window.draft.schedule(window.snapshot('during discard'))
    return removed
  }), false)
  await page.reload()
  assert.equal(await mount(3), 'during discard')
  assert.equal(await page.evaluate(async () => {
    window.draft.dismissRecovery()
    const finishSave = window.draft.beginServerSave()
    window.draft.schedule(window.snapshot('after request'))
    return finishSave()
  }), false)
  await page.reload()
  assert.equal(await mount(3), 'after request')
  assert.equal(await page.evaluate(() => {
    window.draft.dismissRecovery()
    return window.draft.beginServerSave()()
  }), true)
  await page.reload()
  assert.equal(await mount(3), undefined)

  assert.equal(await page.evaluate(async () => {
    const editor = window.draft
    await editor.saveNow(window.snapshot('sent'))
    const finishSave = editor.beginServerSave()
    await finishSave()
    return editor.saveNow(window.snapshot('after success'))
  }), true)
  await page.reload()
  assert.equal(await mount(3), 'after success')
  await page.evaluate(() => window.draft.dismissRecovery())

  // A popup inherits its opener's sessionStorage but needs its own new draft.
  const popup = page.waitForEvent('popup')
  await page.evaluate(() => { window.open('/fixture') })
  let other = await popup
  await other.waitForLoadState()
  await other.clock.install()
  assert.equal(await mount(3, null, 1, other), undefined)
  await Promise.all([
    page.evaluate(() => window.draft.saveNow(window.snapshot('first tab'))),
    other.evaluate(() => window.draft.saveNow(window.snapshot('second tab'))),
  ])
  await Promise.all([page.reload(), other.reload()])
  assert.equal(await mount(3), 'first tab')
  assert.equal(await mount(3, null, 1, other), 'second tab')
  await other.close()
  other = await context.newPage()
  await other.goto(mockBrowserUrl + '/fixture')
  await other.clock.install()
  assert.equal(await mount(3, null, 1, other), 'second tab')
  await other.evaluate(() => {
    window.draft.dismissRecovery()
    window.draft.schedule(window.snapshot('scheduled before logout'))
  })
  await page.evaluate(() => window.draft.logout())
  await other.clock.fastForward(1100)
  await other.waitForFunction(() => window.draft.error?.name === 'AbortError')
  assert.equal(await other.evaluate(() => window.draft.saveNow(window.snapshot('late callback'))), false)
  await Promise.all([page.reload(), other.reload()])
  assert.equal(await mount(3), undefined)
  assert.equal(await mount(3, null, 1, other), undefined)
  assert.equal(await mount(2), 'other account')
})

const { apiUrl, origin } = require('./browserProxy.cjs')

const contexts = new WeakMap()

function activeStreamCount(context) {
  return contexts.get(context).size
}

// route.fulfill buffers the whole body. Forward the real backend stream over
// Playwright's private binding, without opening a browser network connection.
async function installEventStream(context, app) {
  const subscriptions = new Map()
  contexts.set(context, subscriptions)
  await context.exposeBinding('__catchupStream', async ({ frame, page }, id, path) => {
    if (path === null) {
      const active = subscriptions.get(id)
      if (active?.frame === frame) active.stop()
      return
    }
    const url = apiUrl(path)
    if (new URL(frame.url()).origin !== origin || url.pathname !== '/api/generation-jobs/events'
      || !/^(\?after=\d+)?$/.test(url.search) || subscriptions.has(id)) throw new Error('Invalid event stream')
    const controller = new AbortController()
    const stop = () => controller.abort()
    const navigation = changed => { if (changed === frame) stop() }
    subscriptions.set(id, { frame, stop })
    page.once('close', stop)
    page.on('framedetached', navigation)
    page.on('framenavigated', navigation)
    try {
      const cookies = await context.cookies(url.href)
      if (controller.signal.aborted) return
      const headers = { accept: 'text/event-stream', origin: app.origin,
        cookie: cookies.map(cookie => cookie.name + '=' + cookie.value).join('; ') }
      await app.send('GET', url.pathname + url.search, headers, null, {
        signal: controller.signal,
        async onChunk(text) {
          await frame.evaluate(({ id, text }) => window.dispatchEvent(
            new CustomEvent('__catchupEvent', { detail: { id, text } })), { id, text }).catch(stop)
        },
      })
    } finally {
      subscriptions.delete(id)
      page.off('close', stop)
      page.off('framedetached', navigation)
      page.off('framenavigated', navigation)
    }
  })
  await context.addInitScript(() => {
    window.EventSource = class extends EventTarget {
      static CLOSED = 2
      readyState = 0
      id = crypto.randomUUID()
      buffer = ''
      constructor(path) {
        super()
        const receive = ({ detail }) => {
          if (detail.id !== this.id) return
          this.readyState = 1
          this.buffer += detail.text
          const blocks = this.buffer.split(/\r?\n\r?\n/)
          this.buffer = blocks.pop()
          for (const block of blocks) {
            const lines = block.split(/\r?\n/)
            const field = key => lines.filter(line => line.startsWith(key + ':'))
              .map(line => line.slice(key.length + 1).replace(/^ /, '')).join('\n')
            const type = field('event')
            if (type) this.dispatchEvent(new MessageEvent(type, { data: field('data'), lastEventId: field('id') }))
          }
        }
        this.detach = () => window.removeEventListener('__catchupEvent', receive)
        window.addEventListener('__catchupEvent', receive)
        const ended = () => {
          if (this.readyState === 2) return
          this.detach()
          this.readyState = 2
          this.onerror?.(new Event('error'))
        }
        window.__catchupStream(this.id, path).then(ended, ended)
      }
      close() {
        this.readyState = 2
        this.detach()
        window.__catchupStream(this.id, null).catch(() => {})
      }
    }
  })
}

module.exports = { activeStreamCount, installEventStream }

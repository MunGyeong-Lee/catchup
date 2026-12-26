const { realpathSync } = require('node:fs')
const { join } = require('node:path')

const { installEventStream } = require('./browserEvents.cjs')
const { startDisposableApp } = require('./disposableApp.cjs')
const { origin, attachApplication, browserResponse } = require('./browserProxy.cjs')

function checkBrowserEnvironment(environment) {
  if (['CATCHUP_BROWSER_URL', 'CATCHUP_E2E_EMAIL', 'CATCHUP_E2E_PASSWORD', 'CATCHUP_E2E_USER_ID', 'CATCHUP_TEST_SOCKET']
    .some(key => Object.hasOwn(environment, key))) {
    throw new Error('Browser tests reject external URLs and existing accounts')
  }
  if (['CATCHUP_RUN_LIVE_EDITABLE', 'CATCHUP_ACTIVITY_LIVE', 'CATCHUP_HISTORY_LIVE',
    'CATCHUP_PORTFOLIO_LIVE', 'CATCHUP_REGENERATE_LIVE', 'CATCHUP_RUN_LIVE_SIWC']
    .some(key => environment[key] === '1')) throw new Error('Live account tests are forbidden')
  if (environment.CATCHUP_BROWSER_MODE && (!environment.CATCHUP_PLAYWRIGHT_MODULE || !environment.CATCHUP_CHROMIUM)) {
    throw new Error('Browser tests require Playwright and Chromium')
  }
  if (environment.CATCHUP_BROWSER_MODE === 'integration') return origin
  if (environment.CATCHUP_BROWSER_MODE !== undefined && environment.CATCHUP_BROWSER_MODE !== 'mock') {
    throw new Error('Unknown browser test mode')
  }
}

const browserUrl = checkBrowserEnvironment(process.env)
const mockBrowserUrl = process.env.CATCHUP_BROWSER_MODE === 'mock' ? origin : undefined

function staticFile(url) {
  if (url.origin !== origin || url.username || url.password) return
  if (url.pathname === '/' || /^\/oauth\/(google|kakao|naver)\/callback$/.test(url.pathname)) {
    return 'index.html'
  }
  if (/^\/assets\/(NotoSansKR|NanumMyeongjo|NanumGothicCoding)-Regular-[\w-]+\.ttf$/.test(url.pathname)
    || /^\/assets\/OFL-[\w-]+\.txt$/.test(url.pathname)
    || /^\/fonts\/noto-sans-kr\/(OFL\.txt|NotoSansKR-Regular\.woff2)$/.test(url.pathname)) {
    return url.pathname.slice(1)
  }
  if (/^\/assets\/[\w.-]+\.(js|css|svg|png|webp|woff2?)$/.test(url.pathname)) return url.pathname.slice(1)
}

function launchMockBrowser() {
  if (!mockBrowserUrl) throw new Error('Set CATCHUP_BROWSER_MODE=mock')
  return launchBrowser(false)
}

function requireDisposableApp({ nativeEvents = false } = {}) {
  if (!browserUrl) throw new Error('Set CATCHUP_BROWSER_MODE=integration for a disposable backend')
  return launchBrowser(true, nativeEvents)
}

async function launchBrowser(integration, nativeEvents = false) {
  checkBrowserEnvironment(process.env)
  const dist = realpathSync(join(__dirname, '../dist'))
  const { chromium } = require(process.env.CATCHUP_PLAYWRIGHT_MODULE)
  const app = integration ? await startDisposableApp() : null
  let browser
  try {
    const resolverRules = nativeEvents ? 'MAP * ~NOTFOUND, EXCLUDE 127.0.0.1' : 'MAP * ~NOTFOUND'
    browser = await chromium.launch({
      executablePath: process.env.CATCHUP_CHROMIUM,
      args: ['--no-proxy-server', '--host-resolver-rules=' + resolverRules, '--disable-background-networking'],
    })
    browser.once('disconnected', () => app?.close())
    app?.signal.addEventListener('abort', () => browser.close().catch(() => {}), { once: true })
    if (app?.signal.aborted) throw new Error('Disposable backend disconnected')
  } catch (error) {
    app?.close()
    await browser?.close()
    throw error
  }

  async function newContext({ viewport, timezoneId } = {}) {
    const context = await browser.newContext({
      viewport, timezoneId, baseURL: origin, offline: true, serviceWorkers: 'block',
    })
    if (app) {
      attachApplication(context, app)
      await installEventStream(context, app)
    }
    await context.routeWebSocket(/.*/, socket => socket.close())
    await context.route('**/*', async route => {
      const request = route.request()
      const url = new URL(request.url())
      try {
        if (app && url.origin === origin && url.pathname.startsWith('/api/')) {
          return await route.fulfill(await browserResponse(context, request))
        }
        const file = staticFile(url)
        if (request.method() !== 'GET' || !file) return await route.abort()
        const path = join(dist, file)
        if (realpathSync(path) !== path) return await route.abort()
        await route.fulfill({ path, headers: { 'Referrer-Policy': 'origin' } })
      } catch {
        await route.abort().catch(() => {})
      }
    })
    return context
  }
  return {
    newContext,
    newPage: async options => (await newContext(options)).newPage(),
    async close() {
      try {
        await browser.close()
      } finally {
        app?.close()
      }
    },
  }
}

module.exports = { browserUrl, checkBrowserEnvironment, requireDisposableApp, launchMockBrowser, mockBrowserUrl, staticFile }

const origin = 'https://catchup.invalid'
const applications = new WeakMap()

function apiUrl(path) {
  const url = new URL(path, origin)
  if (url.origin !== origin || url.username || url.password || !url.pathname.startsWith('/api/')
    || /%2f|%5c/i.test(url.pathname)) throw new Error('Only same-origin API requests are allowed')
  return url
}

function applicationFor(page) {
  const app = applications.get(page.context?.())
  if (!app || app.signal.aborted) throw new Error('No active disposable backend')
  return app
}

async function proxyRequest(context, path, method, headers, body) {
  const app = applications.get(context)
  if (!app || app.signal.aborted) throw new Error('No active disposable backend')
  const url = apiUrl(path)
  if (!['GET', 'HEAD', 'POST', 'PUT', 'PATCH', 'DELETE'].includes(method)
    || (headers.origin && headers.origin !== origin)) throw new Error('Invalid browser request')
  const outgoing = {}
  for (const name of ['accept', 'content-type', 'sec-fetch-site', 'x-catchup-request', 'last-event-id', 'range']) {
    if (headers[name]) outgoing[name] = headers[name]
  }
  if (headers.origin) outgoing.origin = app.origin
  if (body) outgoing['content-length'] = body.length
  const cookies = await context.cookies(url.href)
  if (cookies.length) outgoing.cookie = cookies.map(cookie => cookie.name + '=' + cookie.value).join('; ')
  const response = await app.send(method, url.pathname + url.search, outgoing, body)
  const resultHeaders = {}
  for (const name of ['content-type', 'content-disposition', 'cache-control', 'x-document-overflow',
    'content-range', 'accept-ranges', 'x-content-type-options']) {
    if (response.headers[name]) resultHeaders[name] = response.headers[name]
  }
  // Share the application's host-only session cookies with both UI and direct fixtures.
  for (const value of response.headers['set-cookie'] || []) {
    const [pair, ...attributes] = value.split(/; */)
    const separator = pair.indexOf('=')
    const name = pair.slice(0, separator)
    const path = attributes.find(attribute => /^path=/i.test(attribute))?.slice(5)
    if (separator < 1 || !path?.startsWith('/api') || attributes.some(a => /^domain=/i.test(a))) {
      throw new Error('Unexpected session cookie')
    }
    const domain = new URL(origin).hostname
    const maxAge = attributes.find(attribute => /^max-age=/i.test(attribute))?.slice(8)
    if (maxAge === '0' || !pair.slice(separator + 1)) {
      await context.clearCookies({ name, domain, path })
    } else {
      await context.addCookies([{ name, value: pair.slice(separator + 1), domain, path,
        httpOnly: true, secure: true, sameSite: 'Strict',
        ...(maxAge ? { expires: Math.floor(Date.now() / 1000) + Number(maxAge) } : {}),
      }])
    }
  }
  return { status: response.status, headers: resultHeaders, body: response.body }
}

async function browserResponse(context, request) {
  return proxyRequest(context, request.url(), request.method(), await request.allHeaders(), request.postDataBuffer())
}

async function fixtureResponse(page, path, { method = 'GET', data, multipart } = {}) {
  applicationFor(page)
  const headers = { origin, 'sec-fetch-site': 'same-origin', 'x-catchup-request': '1' }
  let body
  if (multipart) {
    const form = multipart instanceof FormData ? multipart : new FormData()
    if (form !== multipart) {
      for (const [key, file] of Object.entries(multipart)) {
        form.append(key, new Blob([file.buffer], { type: file.mimeType }), file.name)
      }
    }
    const encoded = new Response(form)
    headers['content-type'] = encoded.headers.get('content-type')
    body = Buffer.from(await encoded.arrayBuffer())
  } else if (data !== undefined) {
    headers['content-type'] = 'application/json'
    body = Buffer.from(JSON.stringify(data))
  }
  const result = await proxyRequest(page.context(), path, method, headers, body)
  return {
    status: () => result.status, ok: () => result.status >= 200 && result.status < 300,
    headers: () => result.headers, body: async () => result.body,
    text: async () => result.body.toString(), json: async () => JSON.parse(result.body.toString()),
  }
}

function attachApplication(context, app) {
  applications.set(context, app)
}

module.exports = { origin, apiUrl, attachApplication, applicationFor, browserResponse, fixtureResponse }

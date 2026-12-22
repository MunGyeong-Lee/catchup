import assert from 'node:assert/strict'
import { once } from 'node:events'
import { readFileSync } from 'node:fs'
import { createServer } from 'node:http'
import { setImmediate } from 'node:timers/promises'
import test from 'node:test'
import { createGenerationFeed, describeJob, fetchGenerationJobStatus, mergeJob } from '../src/generationJobRequests.js'

const examples = JSON.parse(readFileSync(new URL(
  '../../back/src/test/resources/contracts/generation-job-status-examples.json', import.meta.url,
), 'utf8'))
const jobId = examples.queued.body.response.job_id

test('GET reads the contract envelope and preserves HTTP error codes over loopback HTTP', async t => {
  const replies = ['queued', 'missing', 'outside_owner_scope', 'invalid_id']
  const paths = []
  const server = createServer((request, response) => {
    paths.push([request.method, request.url])
    const { http_status: status, body } = examples[replies.shift()]
    response.writeHead(status, { 'Content-Type': 'application/json' })
    response.end(JSON.stringify(body))
  })
  server.listen(0, '127.0.0.1')
  await once(server, 'listening')
  t.after(() => server.close())
  const nativeFetch = globalThis.fetch
  t.mock.method(globalThis, 'fetch', (path, options) =>
    nativeFetch(new URL(path, `http://127.0.0.1:${server.address().port}`), options),
  )

  assert.deepEqual(await fetchGenerationJobStatus(jobId), examples.queued.body.response)
  for (const name of ['missing', 'outside_owner_scope', 'invalid_id']) {
    const id = name === 'invalid_id' ? 'invalid/id' : jobId
    await assert.rejects(fetchGenerationJobStatus(id), {
      code: examples[name].body.error,
      message: examples[name].body.error_message,
      retryable: false,
    })
  }
  assert.deepEqual(paths, [
    ...Array.from({ length: 3 }, () => ['GET', `/api/generation-jobs/${jobId}`]),
    ['GET', '/api/generation-jobs/invalid%2Fid'],
  ])
})

function summary(id, eventId, status, result = {}) {
  return { job_id: id, event_id: eventId, status, created_at: '2026-12-14T10:00:00Z',
    guid_title: '경력기술서', guid_id: 1, ...result }
}

function pageOf(items) {
  return { items, pageNumber: 1, pageSize: 20, totalElements: items.length, totalPages: items.length ? 1 : 0 }
}

function fakeFeed(t) {
  const streams = []
  const notices = []
  class Stream extends EventTarget {
    static CLOSED = 2
    constructor(url) {
      super()
      this.url = url
      streams.push(this)
    }
    send(type, data) {
      this.dispatchEvent(new MessageEvent(type, { data: JSON.stringify(data), lastEventId: String(data.event_id ?? data) }))
    }
    close() { this.closed = true }
  }
  const original = globalThis.EventSource
  globalThis.EventSource = Stream
  t.after(() => { globalThis.EventSource = original })
  return { streams, notices, feed: createGenerationFeed((...notice) => notices.push(notice)) }
}

test('uses one cursor across routes, ignores closed streams and reports each terminal job exactly once', t => {
  const { streams, feed, notices } = fakeFeed(t)
  const stop = feed.connect()
  const [first] = streams
  assert.equal(first.url, '/api/generation-jobs/events')
  first.send('ready', 5)
  first.send('job', summary('first', 6, 'RUNNING'))
  stop()
  assert.equal(first.closed, true)
  const success = summary('first', 7, 'SUCCEEDED', { application_status: 'APPLIED' })
  first.send('job', success)
  assert.equal(notices.length, 0)
  const close = feed.connect()
  const stream = streams[1]
  assert.equal(stream.url, '/api/generation-jobs/events?after=6')
  stream.send('job', success)
  stream.send('job', success)
  stream.send('job', summary('second', 8, 'SUCCEEDED', { application_status: 'EDIT_CONFLICT' }))
  stream.send('job', summary('third', 9, 'FAILED', { failure_reason: 'USAGE_LIMIT_REACHED' }))
  assert.equal(notices.length, 3)
  assert.match(notices[0][1], /경력기술서 · 생성 완료/)
  assert.match(notices[1][1], /편집 충돌/)
  assert.doesNotMatch(notices[1][1], /완료/)
  assert.match(notices[2][1], /한도/)
  close()
})

test('first ready reconciles missed receipts without announcing history or requesting current drafts', async t => {
  const { streams, feed, notices } = fakeFeed(t)
  const pending = summary('accepted', 3, 'FAILED', { failure_reason: 'CONNECTION_UNAVAILABLE' })
  const history = summary('history', 1, 'SUCCEEDED', { application_status: 'APPLIED' })
  const fetch = t.mock.method(globalThis, 'fetch', async () =>
    Response.json({ error: null, response: pageOf([pending, history]) }))
  feed.accept('accepted', '경력기술서')
  const close = feed.connect()
  streams[0].send('ready', 3)
  await setImmediate()
  streams[0].send('job', pending)
  streams[0].send('ready', 3)
  await setImmediate()
  assert.equal(fetch.mock.calls.length, 1)
  assert.equal(notices.length, 1)
  assert.match(notices[0][1], /ChatGPT 연결/)
  close()
})

test('fresh events take precedence over delayed page responses and equal timestamps break by descending ID', () => {
  const queued = summary('a', 1, 'QUEUED')
  const done = summary('a', 5, 'SUCCEEDED', { application_status: 'APPLIED' })
  const failed = summary('b', 6, 'FAILED', { failure_reason: 'unsanitized backend error' })
  const page = [done, failed, queued].reduce(mergeJob, pageOf([queued]))
  assert.deepEqual(page.items, [failed, done])
  assert.equal(page.totalElements, 2)
  assert.doesNotMatch(describeJob(failed).reason, /backend/)
  assert.equal(mergeJob({ ...page, pageNumber: 2 }, summary('c', 7, 'QUEUED')).items.length, 2)
})

test('native reconnect keeps the stream and a closed stream retries from the cursor without polling', async t => {
  const { streams, feed, notices } = fakeFeed(t)
  const running = summary('receipt', 1, 'RUNNING')
  const fetch = t.mock.method(globalThis, 'fetch', async () =>
    Response.json({ error: null, response: pageOf([running]) }))
  t.mock.timers.enable({ apis: ['setTimeout'] })
  feed.accept('receipt', '경력기술서')
  const stop = feed.connect()
  const [initial] = streams
  initial.send('ready', 1)
  await setImmediate()
  initial.readyState = 0
  initial.onerror()
  t.mock.timers.tick(10000)
  assert.equal(streams.length, 1)
  initial.send('ready', 1)
  initial.readyState = EventSource.CLOSED
  initial.onerror()
  t.mock.timers.tick(2000)
  assert.equal(streams[1].url, '/api/generation-jobs/events?after=1')
  streams[1].send('job', summary('receipt', 2, 'SUCCEEDED', { application_status: 'APPLIED' }))
  streams[1].send('ready', 2)
  assert.equal(fetch.mock.calls.length, 1)
  assert.equal(notices.length, 1)
  streams[1].readyState = EventSource.CLOSED
  streams[1].onerror()
  stop()
  t.mock.timers.tick(60000)
  assert.equal(streams.length, 2)
})

test('distinguishes omitted drafts from applied drafts and edit conflicts', () => {
  const description = describeJob({ status: 'SUCCEEDED', application_status: 'OMITTED' })
  assert.equal(description.label, '미반영')
  assert.match(description.reason, /근거가 부족해 기존 내용을 유지/)
})

import assert from 'node:assert/strict'
import { once } from 'node:events'
import { readFileSync } from 'node:fs'
import { createServer } from 'node:http'
import { setImmediate } from 'node:timers/promises'
import test from 'node:test'
import { createGenerationJobPoller, fetchGenerationJobStatus } from '../src/generationJobRequests.js'

const examples = JSON.parse(readFileSync(new URL(
  '../../back/src/test/resources/contracts/generation-job-status-examples.json', import.meta.url,
), 'utf8'))
const jobId = examples.queued.body.response.job_id
const intervalMs = 2000

function exampleResponse(name, requestedJobId = jobId) {
  const { body, http_status: status } = structuredClone(examples[name])
  if (body.response) body.response.job_id = requestedJobId
  return Response.json(body, { status })
}

function setupPoller(t, fetchStatus) {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const fetch = t.mock.method(globalThis, 'fetch', fetchStatus)
  const statuses = []
  const errors = []
  const poller = createGenerationJobPoller({
    onStatus: status => statuses.push(status),
    onError: error => errors.push(error),
  })
  t.after(poller.stop)
  return { poller, fetch, statuses, errors }
}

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

for (const terminal of ['applied', 'edit_conflict', 'connection_failure', 'usage_limit_failure', 'generation_failure']) {
  test(`polls queued and running jobs and stops after ${terminal}`, async t => {
    let completeFirstRequest
    const replies = ['running', terminal]
    const { poller, fetch, statuses, errors } = setupPoller(t, () => {
      if (replies.length < 2 || completeFirstRequest) return exampleResponse(replies.shift())
      return new Promise(resolve => { completeFirstRequest = resolve })
    })

    poller.start(jobId)
    poller.start(jobId)
    poller.retry()
    t.mock.timers.tick(intervalMs * 10)
    assert.equal(fetch.mock.callCount(), 1)

    completeFirstRequest(exampleResponse('queued'))
    await setImmediate()
    for (let step = 0; step < 2; step++) {
      t.mock.timers.tick(intervalMs)
      await setImmediate()
    }
    poller.start(jobId)
    poller.retry()
    t.mock.timers.tick(intervalMs * 10)
    assert.equal(fetch.mock.callCount(), 3)
    assert.deepEqual(statuses, ['queued', 'running', terminal].map(name => examples[name].body.response))
    assert.deepEqual(errors, [])
  })
}

test('stop clears a scheduled poll after leaving', async t => {
  const { poller, fetch, statuses } = setupPoller(t, () => exampleResponse('queued'))
  poller.start(jobId)
  await setImmediate()
  assert.equal(statuses.length, 1)
  poller.stop()
  t.mock.timers.tick(intervalMs)
  assert.equal(fetch.mock.callCount(), 1)
  assert.equal(fetch.mock.calls[0].arguments[1].signal.aborted, true)
})

for (const lateOutcome of ['response', 'error']) {
  test(`aborts abandoned requests and ignores a late ${lateOutcome}`, async t => {
    const nextJobId = 'e90aca54-ca60-4b9a-ba54-512551c1cfcd'
    let settleOldRequest
    const { poller, fetch, statuses, errors } = setupPoller(t, path => {
      if (path.endsWith(nextJobId)) return exampleResponse('applied', nextJobId)
      return new Promise((resolve, reject) => {
        settleOldRequest = lateOutcome === 'response'
          ? () => resolve(exampleResponse('running'))
          : () => reject(new Error('late network failure'))
      })
    })

    poller.start(jobId)
    poller.start(nextJobId)
    assert.equal(fetch.mock.calls[0].arguments[1].signal.aborted, true)
    settleOldRequest()
    await setImmediate()
    t.mock.timers.tick(intervalMs)
    assert.equal(fetch.mock.callCount(), 2)
    assert.deepEqual(statuses.map(status => status.job_id), [nextJobId])
    assert.deepEqual(errors, [])
  })
}

for (const failure of ['network', 'internal_error']) {
  test(`pauses after ${failure} and retries the GET once per retry action`, async t => {
    const replies = [failure, 'running', 'applied']
    const { poller, fetch, statuses, errors } = setupPoller(t, () => {
      const reply = replies.shift()
      if (reply === 'network') throw new TypeError('Network error')
      return exampleResponse(reply)
    })
    poller.start(jobId)
    await setImmediate()
    t.mock.timers.tick(intervalMs)
    assert.equal(fetch.mock.callCount(), 1)
    assert.equal(errors[0].retryable, true)

    poller.retry()
    poller.retry()
    await setImmediate()
    assert.equal(fetch.mock.callCount(), 2)
    t.mock.timers.tick(intervalMs)
    await setImmediate()
    assert.deepEqual(statuses.map(status => status.status), ['RUNNING', 'SUCCEEDED'])
    assert.equal(errors.length, 1)
  })
}

test('a missing job stops polling and cannot be retried', async t => {
  const { poller, fetch, statuses, errors } = setupPoller(t, () => exampleResponse('missing'))
  poller.start(jobId)
  await setImmediate()
  poller.retry()
  t.mock.timers.tick(intervalMs)
  assert.equal(fetch.mock.callCount(), 1)
  assert.equal(errors[0].code, 'GENERATION_JOB_NOT_FOUND')
  assert.deepEqual(statuses, [])
})

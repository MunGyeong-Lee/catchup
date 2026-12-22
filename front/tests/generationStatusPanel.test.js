import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { after, before, test } from 'node:test'
import { fileURLToPath } from 'node:url'
import { createElement } from 'react'
import { renderToStaticMarkup } from 'react-dom/server'
import { createServer } from 'vite'

const examples = JSON.parse(readFileSync(new URL(
  '../../back/src/test/resources/contracts/generation-job-status-examples.json', import.meta.url,
), 'utf8'))

let vite
let GenerationStatusPanel

before(async () => {
  vite = await createServer({
    root: fileURLToPath(new URL('..', import.meta.url)),
    server: { middlewareMode: true, ws: false, watch: null },
  })
  const panelModule = await vite.ssrLoadModule('/src/GenerationStatusPanel.jsx')
  GenerationStatusPanel = panelModule.default
})

after(async () => {
  await vite?.close()
})

function renderPanel(job) {
  return renderToStaticMarkup(createElement(GenerationStatusPanel, { job }))
}

test('renders nothing before a job is available', () => {
  assert.equal(renderPanel(null), '')
})

test('announces queued and running jobs separately', () => {
  assert.match(renderPanel(examples.queued.body.response),
    /data-kind="info" role="status">.*초안 생성을 기다리고 있어요\./)
  assert.match(renderPanel(examples.running.body.response),
    /data-kind="info" role="status">.*초안을 생성하고 있어요\./)
})

for (const [exampleName, message] of [
  ['connection_failure', '생성에 필요한 ChatGPT 연결을 확인해 주세요.'],
  ['usage_limit_failure', '생성 사용 한도에 도달했어요.'],
  ['generation_failure', '초안을 생성하지 못했어요.'],
]) {
  test(`announces the ${exampleName} message`, () => {
    const markup = renderPanel(examples[exampleName].body.response)
    assert.match(markup, /data-kind="danger" role="alert"/)
    assert.ok(markup.includes(message))
  })
}

test('announces completion when the job result is applied', () => {
  assert.match(renderPanel(examples.applied.body.response),
    /data-kind="success" role="status">.*생성한 초안을 가이드에 반영했어요\./)
})

test('renders a conflict draft alongside the current edit without replacing it', () => {
  const currentEdit = '사용자가 작성 중인 문단입니다.'
  const job = examples.edit_conflict.body.response
  const markup = renderToStaticMarkup(createElement('div', null,
    createElement('textarea', { defaultValue: currentEdit }),
    createElement(GenerationStatusPanel, { job }),
  ))

  assert.ok(markup.includes(`<textarea>${currentEdit}</textarea>`))
  assert.match(markup, /data-kind="warning" role="status">.*생성 중 편집 내용이 바뀌어/)
  assert.match(markup, /<strong>2페이지 문단 1<\/strong><p>반복 작업을 자동화했습니다\.<\/p>/)
  assert.doesNotMatch(renderPanel(job), /<(textarea|button|input)\b|contenteditable/i)
})

test('preserves conflict draft order and renders draft text as text', () => {
  const appliedJob = examples.applied.body.response
  const [firstDraft, secondDraft] = appliedJob.result.drafts
  const job = {
    ...appliedJob,
    result: {
      application_status: 'EDIT_CONFLICT',
      drafts: [firstDraft, { ...secondDraft, content: '첫 줄\n<strong>둘째 줄</strong>' }],
    },
  }

  assert.match(renderPanel(job),
    /1페이지 블록 7.*2페이지 블록 9.*첫 줄\n&lt;strong&gt;둘째 줄&lt;\/strong&gt;/s)
})

test('shows only used source IDs and asks for missing facts without filling the block', () => {
  const job = structuredClone(examples.applied.body.response)
  job.result.drafts = [
    { target: { page_number: 1, block_id: 1 }, content: 'SQLD 2024.06.21', source_ids: [17], omitted: true },
    { target: { page_number: 1, block_id: 2 }, content: '', source_ids: [], omitted: true },
  ]
  const markup = renderPanel(job)
  assert.match(markup, /SQLD 2024.06.21.*사용한 소스 #17/)
  assert.match(markup, /1페이지 블록 2.*근거가 부족한 항목은 생략/)
  job.result.drafts.shift()
  job.result.application_status = 'OMITTED'
  assert.match(renderPanel(job), /기존 내용을 유지/)
})

test('reports the remaining output problem after failed correction without exposing a draft', () => {
  const markup = renderPanel({ ...examples.usage_limit_failure.body.response, quality: [{
    target: { page_number: 2, block_id: 3 }, attempts: 1,
    detected: ['중복', '잘림'], remaining: ['잘림'],
  }] })
  assert.match(markup, /2페이지 블록 3/)
  assert.match(markup, /남은 문제 — 잘림/)
  assert.match(markup, /원본을 유지/)
  assert.doesNotMatch(markup, /2회 한도/)
})

test('offers only missing fields after generation and defaults to one-time use', () => {
  const job = structuredClone(examples.applied.body.response)
  job.result.drafts[0].questions = [{ name: '검색', sourceId: 7, fields: ['outcome'] }]
  const markup = renderPanel(job)
  assert.match(markup, /검색 #7 · 부족한 정보 보완/)
  assert.match(markup, /어떤 성과/)
  assert.match(markup, /이번에만 사용해 생성/)
  assert.doesNotMatch(markup, /언제 시작|직접 맡은 일|type="checkbox"/)
})

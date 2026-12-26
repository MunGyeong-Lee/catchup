import assert from 'node:assert/strict'
import test from 'node:test'
import { copyTemplate, deleteTemplate, getTemplate, getTemplates, newTemplate, saveTemplate } from '../src/document/templates/documentTemplates.js'

test('새 템플릿은 독립된 빈 페이지를 가지며 자기소개서를 지원하지 않는다', async () => {
  const first = newTemplate('RESUME')
  assert.deepEqual(first.structure.pages[0].blocks, [])
  assert.notEqual(first.structure.pages[0].pageId, newTemplate('RESUME').structure.pages[0].pageId)
  assert.throws(() => newTemplate('COVER_LETTER'))
  await assert.rejects(copyTemplate({ documentType: 'COVER_LETTER' }))
})

test('등록·조회·수정·적용·삭제에서 저장 버전과 문서 구조를 전달한다', async t => {
  const draft = { ...newTemplate('PORTFOLIO'), title: '제목' }
  const saved = { ...draft, revision: 0, templateId: 7 }
  const content = newTemplate('PORTFOLIO').structure
  const calls = []
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    calls.push([options.method, url, options.body && JSON.parse(options.body)])
    if (options.method !== 'GET') assert.equal(options.headers['X-Catchup-Request'], '1')
    return Response.json({ error: null, response: url.includes('/copy?') ? content : saved })
  })
  await saveTemplate(draft)
  await getTemplates('PORTFOLIO', 1)
  await getTemplate(7)
  await saveTemplate(saved)
  assert.deepEqual(await copyTemplate(saved), { templateId: 7, documentType: 'PORTFOLIO', content })
  await deleteTemplate(saved)
  assert.deepEqual(calls, [
    ['POST', '/api/templates', draft],
    ['GET', '/api/templates?documentType=PORTFOLIO&page_number=1&page_size=20', undefined],
    ['GET', '/api/templates/7', undefined],
    ['PUT', '/api/templates/7', { ...draft, revision: 0 }],
    ['GET', '/api/templates/7/copy?documentType=PORTFOLIO', undefined],
    ['DELETE', '/api/templates/7?revision=0', undefined],
  ])
})

test('충돌한 편집을 자동으로 덮어쓰지 않는다', async t => {
  t.mock.method(globalThis, 'fetch', async () => Response.json({ error: 'DOCUMENT_REVISION_CONFLICT' }, { status: 409 }))
  await assert.rejects(saveTemplate({ ...newTemplate('CAREER_DESCRIPTION'), templateId: 1, revision: 2 }), /다시 열어/)
})

import assert from 'node:assert/strict'
import { test } from 'node:test'
import { applyAnswerChanges, changesLockedQuestion, countCharacters, moveQuestion, validateQuestions } from './questions.js'

const content = {
  schemaVersion: 1,
  questions: ['지원 동기', '입사 후 목표'].map((question, index) => ({
    questionId: crypto.randomUUID(), question, answer: String(index), maxLength: 3,
  })),
}

function changeFirst(fields) {
  return { ...content, questions: [{ ...content.questions[0], ...fields }, content.questions[1]] }
}

test('empty documents are valid but the questions array is required', () => {
  const empty = { schemaVersion: 1, questions: [] }
  assert.equal(validateQuestions(empty), '')
  assert.deepEqual(applyAnswerChanges(empty, empty), empty)
  assert.ok(validateQuestions({ schemaVersion: 1 }))
  assert.ok(validateQuestions({ ...empty, questions: null }))
})

test('AI changes validate only edited answers and preserve unfinished siblings', () => {
  for (const fields of [{ question: '' }, { maxLength: null }, { answer: '1234' }]) {
    const draft = changeFirst(fields)
    assert.ok(validateQuestions(draft))
    const proposal = structuredClone(draft)
    proposal.questions[1].answer = '수정'
    const result = applyAnswerChanges(draft, proposal)
    assert.equal(result.questions[0], draft.questions[0])
    assert.equal(result.questions[1].answer, '수정')
    assert.equal(draft.questions[1].answer, '1')
    proposal.questions[0].question = '임의 변경'
    assert.throws(() => applyAnswerChanges(draft, proposal))
  }
  const draft = changeFirst({ question: '' })
  assert.throws(() => applyAnswerChanges(draft, changeFirst({ question: '', answer: '수정' })))
  const proposal = structuredClone(draft)
  proposal.questions[1].answer = '1234'
  assert.throws(() => applyAnswerChanges(draft, proposal), /초과/)
})

test('locks prevent deletion, history edits and adjacent moves while other questions stay editable', () => {
  const { questions } = content
  const [first, second] = questions
  const lockedIds = [second.questionId]
  assert.equal(changesLockedQuestion(questions, [first], lockedIds), true)
  for (const change of [{ answer: 'undo' }, { question: '변경' }, { maxLength: 10 }]) {
    assert.equal(changesLockedQuestion(questions, [first, { ...second, ...change }], lockedIds), true)
  }
  assert.equal(changesLockedQuestion(questions, [{ ...second }], lockedIds), false)
  assert.equal(changesLockedQuestion(questions, changeFirst({ answer: '수정' }).questions, lockedIds), false)
  assert.equal(moveQuestion(questions, 0, 1, lockedIds), questions)
  assert.equal(moveQuestion(questions, 1, -1, lockedIds), questions)
})

test('moving preserves identity, answers, limits and the original order in the input', () => {
  const [first, second] = content.questions
  const moved = moveQuestion(content.questions, 0, 1)
  assert.deepEqual(moved, [second, first])
  assert.deepEqual(moveQuestion(moved, 1, -1), [first, second])
  assert.deepEqual(content.questions, [first, second])
  assert.equal(moveQuestion(moved, 0, -1), moved)
})

test('counts code points including whitespace and accepts the exact limit', () => {
  assert.equal(countCharacters('가 😀'), 3)
  const next = changeFirst({ answer: '가\n😀' })
  assert.equal(validateQuestions(next), '')
  assert.deepEqual(applyAnswerChanges(content, next), next)
  assert.equal(content.questions[0].answer, '0')
  assert.match(validateQuestions(changeFirst({ answer: '가\n😀나' })), /초과/)
})

test('rejects malformed items and edits outside plain answers', () => {
  for (const fields of [
    { question: '다른 질문' }, { question: ' ' }, { maxLength: 4 }, { maxLength: 0 },
    { maxLength: 1.5 }, { questionId: crypto.randomUUID() }, { questionId: content.questions[1].questionId },
    { answer: '1234' }, { answer: { type: 'image' } }, { assetId: crypto.randomUUID() },
  ]) {
    assert.throws(() => applyAnswerChanges(content, changeFirst(fields)))
  }
  for (const answer of ['![사진](url)', '<img src="x">', 'data:image/png;base64,abc']) {
    assert.match(validateQuestions(changeFirst({ answer, maxLength: 100 })), /이미지/)
  }
  for (const patch of [
    { schemaVersion: 2 }, { pages: [] }, { templateId: 1 }, { questions: [] },
    { questions: content.questions.slice(1) }, { questions: [...content.questions].reverse() },
  ]) {
    assert.throws(() => applyAnswerChanges(content, { ...content, ...patch }))
  }
})

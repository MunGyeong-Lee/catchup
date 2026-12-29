const questionIdPattern = /^[\da-f]{8}-(?:[\da-f]{4}-){3}[\da-f]{12}$/i
const imagePattern = /<\s*(?:img|picture|svg|image)\b|!\[[^\]]*\]\s*(?:\(|\[)|data:image\//i

export function countCharacters(answer) {
  return Array.from(answer).length
}

export function answerError({ answer, maxLength }) {
  if (!Number.isSafeInteger(maxLength) || maxLength < 1) return '글자 수 제한을 양의 정수로 입력하세요.'
  if (typeof answer !== 'string' || imagePattern.test(answer)) return '답변에는 이미지 없이 텍스트만 입력하세요.'
  if (countCharacters(answer) > maxLength) return '글자 수 제한을 초과했습니다.'
  return ''
}

function validateStructure(content) {
  if (content?.schemaVersion !== 1 || !Array.isArray(content.questions) || Object.keys(content).length !== 2) {
    return '자기소개서 형식이 올바르지 않습니다.'
  }
  const ids = new Set()
  for (const item of content.questions) {
    if (typeof item?.questionId !== 'string' || !questionIdPattern.test(item.questionId)
      || ids.has(item.questionId.toLowerCase()) || Object.keys(item).length !== 4
      || !Object.hasOwn(item, 'question') || !Object.hasOwn(item, 'answer') || !Object.hasOwn(item, 'maxLength')) {
      return '문항 형식 또는 식별자가 올바르지 않습니다.'
    }
    ids.add(item.questionId.toLowerCase())
  }
  return ''
}

function validateQuestion(item) {
  if (typeof item.question !== 'string' || !item.question.trim()) return '문항을 입력하세요.'
  return answerError(item)
}

export function validateQuestions(content) {
  const structureError = validateStructure(content)
  if (structureError) return structureError
  for (const item of content.questions) {
    const error = validateQuestion(item)
    if (error) return error
  }
  return ''
}

export function applyAnswerChanges(content, nextContent) {
  const structureError = validateStructure(nextContent)
  if (structureError) throw new Error(structureError)
  if (content.schemaVersion !== nextContent.schemaVersion || content.questions.length !== nextContent.questions.length) {
    throw new Error('답변만 변경할 수 있습니다.')
  }
  const questions = content.questions.map((item, index) => {
    const next = nextContent.questions[index]
    if (item.questionId !== next.questionId || item.question !== next.question || item.maxLength !== next.maxLength) {
      throw new Error('답변만 변경할 수 있습니다.')
    }
    if (item.answer === next.answer) return item
    const error = validateQuestion(next)
    if (error) throw new Error(error)
    return { ...item, answer: next.answer }
  })
  return { ...content, questions }
}

// Compare by ID so deleting an unrelated earlier question remains possible.
export function changesLockedQuestion(questions, nextQuestions, lockedIds) {
  return questions.some(item => {
    if (!lockedIds.includes(item.questionId)) return false
    const next = nextQuestions.find(candidate => candidate.questionId === item.questionId)
    return !next || next.question !== item.question || next.answer !== item.answer || next.maxLength !== item.maxLength
  })
}

export function moveQuestion(questions, index, offset, lockedIds = []) {
  const target = index + offset
  if (!questions[index] || !questions[target]) return questions
  if (questions.slice(Math.min(index, target), Math.max(index, target) + 1)
    .some(item => lockedIds.includes(item.questionId))) return questions
  const reordered = [...questions]
  reordered.splice(target, 0, ...reordered.splice(index, 1))
  return reordered
}

// History restores whole arrays, so a locked question must also keep its position.
export function canRestoreQuestions(current, target, lockedIds) {
  return Boolean(target) && current.every((item, index) =>
    !lockedIds.includes(item.questionId) || sameQuestion(item, target[index]))
}

function sameQuestion(item, other) {
  return item === other || (item.questionId === other?.questionId && item.question === other.question
    && item.maxLength === other.maxLength && item.answer === other.answer)
}

// Streaming, completion and rollback can publish a new answer even after the lock disappears.
// Keep the consecutive edits that did not touch the replaced question on either stack.
export function syncQuestionHistory(history, questions) {
  const { current, past, future } = history
  const changedIds = []
  if (current.length !== questions.length) return { current: questions, past: [], future: [] }
  for (const [index, item] of current.entries()) {
    const next = questions[index]
    if (sameQuestion(item, next)) continue
    if (!sameQuestion({ ...item, answer: next.answer }, next)) return { current: questions, past: [], future: [] }
    changedIds.push(item.questionId)
  }
  if (!changedIds.length) return { ...history, current: questions }

  function updateStack(stack) {
    const boundary = stack.findLastIndex(snapshot => !canRestoreQuestions(current, snapshot, changedIds))
    return stack.slice(boundary + 1).map(snapshot =>
      snapshot.map((item, index) => changedIds.includes(item.questionId) ? questions[index] : item))
  }
  return { current: questions, past: updateStack(past), future: updateStack(future) }
}

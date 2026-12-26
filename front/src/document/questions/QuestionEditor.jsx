import { useState } from 'react'
import { answerError, changesLockedQuestion, countCharacters, moveQuestion } from './questions.js'
import './QuestionEditor.css'

function CopyAnswer({ answer }) {
  const [result, setResult] = useState(null)

  async function copyAnswer() {
    try {
      await navigator.clipboard.writeText(answer)
      setResult({ answer, message: '복사했습니다.' })
    } catch {
      setResult({ answer, message: '복사하지 못했습니다. 답변을 직접 선택해 복사하세요.' })
    }
  }

  return <>
    <button type="button" disabled={!answer} onClick={copyAnswer}>답변 복사</button>
    <span role="status">{result?.answer === answer && result.message}</span>
  </>
}

export default function QuestionEditor({ content, onChange, disabled = false, onSelectionChange, lockedIds = [] }) {
  const { questions } = content
  function replaceQuestions(nextQuestions) {
    if (disabled || questions === nextQuestions || changesLockedQuestion(questions, nextQuestions, lockedIds)) return
    onChange({ ...content, questions: nextQuestions })
  }

  function addQuestion() {
    replaceQuestions([...questions, {
      questionId: crypto.randomUUID(), question: '', answer: '', maxLength: 500,
    }])
  }

  return <section className="question-editor" aria-label="자기소개서 문항">
    {questions.map((item, index) => {
      const error = answerError(item)
      function updateQuestion(changes) {
        replaceQuestions(questions.map(question => question === item ? { ...question, ...changes } : question))
      }

      const locked = lockedIds.includes(item.questionId)
      return <fieldset disabled={disabled || locked} key={item.questionId}
        onFocus={() => onSelectionChange?.({ questionId: item.questionId })}>
        <legend>문항 {index + 1}{locked && ' (잠김)'}</legend>
        <div>
          <button type="button" disabled={!index || lockedIds.includes(questions[index - 1].questionId)}
            onClick={() => replaceQuestions(moveQuestion(questions, index, -1, lockedIds))}>위로</button>
          <button type="button" disabled={index === questions.length - 1 || lockedIds.includes(questions[index + 1].questionId)}
            onClick={() => replaceQuestions(moveQuestion(questions, index, 1, lockedIds))}>아래로</button>
          <button type="button"
            onClick={() => replaceQuestions(questions.filter(question => question !== item))}>삭제</button>
        </div>
        <label>질문
          <textarea required rows={2} value={item.question}
            onChange={event => updateQuestion({ question: event.target.value })} />
        </label>
        <label>답변 글자 수 제한
          <input type="number" min="1" required value={item.maxLength ?? ''}
            onChange={event => updateQuestion({ maxLength: event.target.value === '' ? null : event.target.valueAsNumber })} />
        </label>
        <label>답변
          <textarea rows={6} aria-invalid={!!error} value={item.answer}
            onChange={event => updateQuestion({ answer: event.target.value })} />
        </label>
        <div>
          <span>{countCharacters(item.answer)} / {item.maxLength ?? '–'}자</span>
          <CopyAnswer answer={item.answer} />
        </div>
        {error && <p role="alert">{error}</p>}
      </fieldset>
    })}
    <button type="button" disabled={disabled} onClick={addQuestion}>문항 추가</button>
  </section>
}

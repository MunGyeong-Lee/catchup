import { createPortal } from 'react-dom'
import { Redo2, Undo2 } from 'lucide-react'
import { useState } from 'react'
import { answerError, canRestoreQuestions, changesLockedQuestion, countCharacters, moveQuestion, syncQuestionHistory } from './questions.js'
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

export default function QuestionEditor({ historyTarget, content, onChange, disabled = false, onSelectionChange, lockedIds = [] }) {
  const { questions } = content
  const [history, setHistory] = useState({ current: questions, past: [], future: [] })
  if (history.current !== questions) setHistory(syncQuestionHistory(history, questions))
  const canUndo = !disabled && canRestoreQuestions(questions, history.past.at(-1), lockedIds)
  const canRedo = !disabled && canRestoreQuestions(questions, history.future.at(-1), lockedIds)
  function restoreQuestions(redo) {
    if (redo ? !canRedo : !canUndo) return
    const { past, future } = history
    const current = (redo ? future : past).at(-1)
    setHistory({ current, past: redo ? [...past, questions] : past.slice(0, -1),
      future: redo ? future.slice(0, -1) : [...future, questions] })
    onChange({ ...content, questions: current })
  }
  function handleHistoryKey(event) {
    if (!(event.metaKey || event.ctrlKey) || event.nativeEvent.isComposing) return
    const key = event.key.toLowerCase()
    if (key !== 'z' && key !== 'y') return
    event.preventDefault()
    restoreQuestions(event.shiftKey || key === 'y')
  }
  function replaceQuestions(nextQuestions) {
    if (disabled || questions === nextQuestions || changesLockedQuestion(questions, nextQuestions, lockedIds)) return
    setHistory({ current: nextQuestions, past: [...history.past.slice(-99), questions], future: [] })
    onChange({ ...content, questions: nextQuestions })
  }

  function addQuestion() {
    replaceQuestions([...questions, {
      questionId: crypto.randomUUID(), question: '', answer: '', maxLength: 500,
    }])
  }

  return <section className="question-editor" aria-label="자기소개서 문항" onKeyDownCapture={handleHistoryKey}>
    {historyTarget && createPortal(<>
      <button type="button" aria-label="실행취소" title="실행취소" disabled={!canUndo}
        onClick={() => restoreQuestions(false)}><Undo2 size={20} /></button>
      <button type="button" aria-label="재실행" title="재실행" disabled={!canRedo}
        onClick={() => restoreQuestions(true)}><Redo2 size={20} /></button>
    </>, historyTarget)}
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

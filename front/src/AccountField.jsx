import { useRef, useState } from 'react'

export default function AccountField({ name, label, value, onChange, signup, busy }) {
  const input = useRef(null)
  const [visible, setVisible] = useState(false)
  const secret = name === 'password'
  const nickname = name === 'name'

  function updateValue(next) {
    if (!next) setVisible(false)
    onChange(next)
  }

  return <div className="account-field">
    <input ref={input} id={'account-' + name} name={name} required={!nickname} disabled={busy}
      type={secret ? (visible ? 'text' : 'password') : nickname ? 'text' : 'email'}
      autoComplete={secret ? (signup ? 'new-password' : 'current-password') : nickname ? 'nickname' : 'username'}
      autoCapitalize="none" spellCheck={false} maxLength={secret ? 128 : nickname ? 50 : 254}
      placeholder=" " value={value} onChange={event => updateValue(event.target.value)} />
    <label htmlFor={'account-' + name}>{label}</label>
    {value && <div className="field-actions">
      {secret && <button type="button" disabled={busy} aria-label={visible ? '비밀번호 숨기기' : '비밀번호 표시'}
        onClick={() => { setVisible(!visible); input.current.focus() }}>
        <svg width="21" height="21" viewBox="0 0 24 24" fill="none" stroke="currentColor"
          strokeWidth="1.7" strokeLinecap="round" aria-hidden="true">
          <path d="M2 12Q12 -3 22 12Q12 27 2 12Z" /><circle cx="12" cy="12" r="3" />
          {!visible && <path d="M3 3L21 21" />}
        </svg>
      </button>}
      <button type="button" aria-label={label + ' 지우기'} disabled={busy}
        onClick={() => { updateValue(''); input.current.focus() }}>
        <svg width="18" height="18" viewBox="0 0 20 20" aria-hidden="true">
          <circle cx="10" cy="10" r="9" fill="currentColor" />
          <path d="M7 7l6 6m0-6-6 6" stroke="white" strokeWidth="1.6" strokeLinecap="round" />
        </svg>
      </button>
    </div>}
  </div>
}

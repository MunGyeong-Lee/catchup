export function PageState({ kind = 'empty', title, children }) {
  return (
    <div className="page-state" data-kind={kind}>
      <span className="page-state-icon" aria-hidden="true" />
      {kind === 'empty'
        ? <h2>{title}</h2>
        : <p role={kind === 'error' ? 'alert' : 'status'}>{title}</p>}
      {children}
    </div>
  )
}

export function SectionMessage({ kind = 'info', children }) {
  const role = kind === 'danger' ? 'alert' : 'status'
  const icon = { info: 'i', danger: '!', warning: '!', success: '✓' }[kind]
  return (
    <div className="section-message" data-kind={kind} role={role}>
      <span className="section-message-icon" aria-hidden="true">{icon}</span>
      <div className="section-message-body">{children}</div>
    </div>
  )
}

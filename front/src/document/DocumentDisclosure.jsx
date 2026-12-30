import { ChevronRight } from 'lucide-react'
import './DocumentDisclosure.css'

export default function DocumentDisclosure({ icon: Icon, title, badge, initiallyOpen = false, children }) {
  return <details className="document-disclosure" open={initiallyOpen}>
    <summary>
      <Icon size={18} aria-hidden="true" />
      <span>{title}</span>
      {badge && <span className="document-disclosure-count">{badge}</span>}
      <ChevronRight size={18} aria-hidden="true" />
    </summary>
    <div className="document-disclosure-content">{children}</div>
  </details>
}

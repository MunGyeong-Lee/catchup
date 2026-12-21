import { useContext, useState } from 'react'
import { SessionContext } from './sessionContext.js'
import catchupBottle from './assets/catchup-bottle.png'

function AccountIdentity({ user }) {
  const [failedImage, setFailedImage] = useState(null)
  const display = user.name || user.email || user.providerLabel || '내 계정'
  const photo = user.profile_image_url
  return <div className="account-identity" title={user.email || display}>
    {photo && photo !== failedImage &&
      <img src={photo} alt="" width="28" height="28" referrerPolicy="no-referrer" onError={() => setFailedImage(photo)} />}
    <span>{display}</span>
  </div>
}

export default function CareerLibraryHeader({ children, filters }) {
  const session = useContext(SessionContext)
  const account = session && (
    <div className="session-user">
      <AccountIdentity user={session.user} />
      <button type="button" onClick={session.openSocial} disabled={session.loggingOut}>계정 연동</button>
      <button type="button" onClick={session.logout} disabled={session.loggingOut}>
        {session.loggingOut ? '로그아웃 중…' : '로그아웃'}
      </button>
      {session.logoutFailed && <div role="alert">로그아웃하지 못했어요. 다시 시도해 주세요.</div>}
    </div>
  )
  const brand = (
    <div className="career-brand">
      <img src={catchupBottle} alt="" width="24" height="36" />
      <strong>Catchup</strong>
    </div>
  )

  return (
    <header className="career-library-header">
      {children ? (
        <nav className="career-header-inner" aria-label="소스 카테고리">
          {brand}
          <div className="career-nav-links">{children}</div>
          {account}
          {filters}
        </nav>
      ) : <div className="career-header-inner">{brand}{account}</div>}
    </header>
  )
}

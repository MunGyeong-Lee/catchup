import catchupBottle from './assets/catchup-bottle.png'

export default function CareerLibraryHeader({ children, filters }) {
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
          {filters}
        </nav>
      ) : <div className="career-header-inner">{brand}</div>}
    </header>
  )
}

export function ListScreen() {
  return (
    <div className="screen">
      <header className="top-bar list-top-bar">
        <div className="brand">
          <Logo />
          <span>otoscope</span>
        </div>
      </header>
      <main className="list-main">
        <div className="list-heading">
          <h1>Pending your review</h1>
          <p>CLs waiting on you, newest activity first.</p>
        </div>
      </main>
    </div>
  )
}

function Logo() {
  return (
    <span className="logo" aria-hidden="true">
      <svg width="16" height="16" viewBox="0 0 16 16" fill="none" stroke="#FFFFFF" strokeWidth="1.75" strokeLinecap="round">
        <path d="M5 3v10M11 3v4a3 3 0 0 1-3 3H5" />
      </svg>
    </span>
  )
}

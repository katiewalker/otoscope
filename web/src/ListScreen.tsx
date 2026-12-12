import { Logo } from './components/Logo'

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

import { Logo } from '../components/Logo'
import { SignedIn } from '../components/SignedIn'
import { UserMenu } from '../components/UserMenu'

export function ListScreen() {
  return (
    <SignedIn>
      <div className="screen">
        <header className="top-bar list-top-bar">
          <div className="brand">
            <Logo />
            <span>otoscope</span>
          </div>
          <UserMenu />
        </header>
        <main className="list-main">
          <div className="list-heading">
            <h1>Pending your review</h1>
            <p>CLs waiting on you, newest activity first.</p>
          </div>
        </main>
      </div>
    </SignedIn>
  )
}

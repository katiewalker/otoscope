import './SignedIn.css'
import type { ReactNode } from 'react'
import { useQuery } from '@tanstack/react-query'
import { isSignedOut } from '../api/client'
import { viewerQuery } from '../api/queries'
import { Logo } from './Logo'

/** Shows children once the user is signed in, or a sign-in page if not. */
export function SignedIn({ children }: { children: ReactNode }) {
  const viewer = useQuery(viewerQuery)
  if (viewer.isPending) return null
  if (viewer.error && isSignedOut(viewer.error)) return <SignInPage />
  if (viewer.error)
    return <p className="page-message">Couldn't reach otoscope. {viewer.error.message}</p>
  return <>{children}</>
}

export function signInHref() {
  const here = window.location.pathname + window.location.search
  return `/auth/login?returnTo=${encodeURIComponent(here)}`
}

function SignInPage() {
  return (
    <main className="sign-in">
      <Logo />
      <h1>otoscope</h1>
      <p>Code review for GitHub pull requests.</p>
      <a className="button primary" href={signInHref()}>
        Sign in with GitHub
      </a>
    </main>
  )
}

import './ListScreen.css'
import { useState } from 'react'
import { ChangeListRow } from '../components/ChangeListRow'
import { Logo } from '../components/Logo'
import { SearchBox } from '../components/SearchBox'
import { SignedIn } from '../components/SignedIn'
import { UserMenu } from '../components/UserMenu'
import { useLiveChangeLists } from '../useLiveChangeLists'
import { useChangeListsScreen } from '../viewModels'

export function ListScreen() {
  return (
    <SignedIn>
      <ListScreenBody />
    </SignedIn>
  )
}

function ListScreenBody() {
  const [search, setSearch] = useState('')
  useLiveChangeLists()
  const { model, error, isPending, hasNextPage, fetchNextPage, isFetchingNextPage } =
    useChangeListsScreen(search)
  return (
    <div className="screen">
      <header className="top-bar list-top-bar">
        <div className="brand">
          <Logo />
          <span>otoscope</span>
        </div>
        <SearchBox value={search} onChange={setSearch} />
        <UserMenu />
      </header>
      <main className="list-main">
        <div className="list-heading">
          <h1>Pending your review{model && ` · ${model.count}`}</h1>
          <p>CLs waiting on you, most recently updated first.</p>
        </div>
        {model?.searchLimitReached && (
          <p className="warning-bar" role="status">
            GitHub found more CLs than its search can return, so some aren't listed here.{' '}
            <a href={GITHUB_SEARCH}>See the rest on GitHub</a>.
          </p>
        )}
        {isPending && <p className="page-message">Loading…</p>}
        {error && <p className="page-message">Couldn't load your CLs. {error.message}</p>}
        {model?.empty === 'nothing-waiting' && (
          <p className="page-message">Nothing waiting on you.</p>
        )}
        {model?.empty === 'no-match' && <p className="page-message">No CLs match the search.</p>}
        {model && model.changeLists.length > 0 && (
          <section className="cl-list" aria-label={`${model.count} CLs`}>
            <div className="cl-rows">
              {model.changeLists.map((cl) => (
                <ChangeListRow
                  key={`${cl.changeList.owner}/${cl.changeList.repo}#${cl.changeList.changeListNumber}`}
                  cl={cl}
                />
              ))}
            </div>
          </section>
        )}
        {hasNextPage && (
          <button
            className="show-more"
            onClick={() => {
              void fetchNextPage()
            }}
            disabled={isFetchingNextPage}
          >
            {isFetchingNextPage ? 'Loading…' : 'Show more'}
          </button>
        )}
      </main>
    </div>
  )
}

// The same search the backend runs, on github.com.
const GITHUB_SEARCH = `https://github.com/search?type=pullrequests&q=${encodeURIComponent(
  'is:open is:pr (user-review-requested:@me OR reviewed-by:@me) sort:updated-desc',
)}`

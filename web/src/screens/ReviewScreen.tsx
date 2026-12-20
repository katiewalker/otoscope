import './ReviewScreen.css'
import { useEffect } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link, useNavigate } from '@tanstack/react-router'
import { ApiError } from '../api/client'
import { changeListQuery } from '../api/queries'
import { FileList } from '../components/FileList'
import { SignedIn } from '../components/SignedIn'
import { Timeline } from '../components/Timeline'
import { presetCommits, rangeRequest } from '../range'
import { reviewRoute } from '../router'

export function ReviewScreen() {
  return (
    <SignedIn>
      <ReviewScreenBody />
    </SignedIn>
  )
}

function ReviewScreenBody() {
  const changeList = reviewRoute.useParams()
  const search = reviewRoute.useSearch()
  const navigate = useNavigate()
  const changeListDetails = useQuery(changeListQuery(changeList, rangeRequest(search)))
  const preset = changeListDetails.data && presetCommits(search, changeListDetails.data)
  const from = preset?.from
  const to = preset?.to
  useEffect(() => {
    // Swap the preset for the commits it stands for, so new pushes don't move the view.
    if (from && to) void navigate({ to: '.', search: { from, to }, replace: true })
  }, [from, to, navigate])
  const { owner, repo, changeListNumber } = changeList
  return (
    <div className="screen">
      <header className="top-bar review-header">
        <Link to="/" className="back-link" aria-label="Back to pending reviews">
          <svg
            width="16"
            height="16"
            viewBox="0 0 16 16"
            fill="none"
            stroke="currentColor"
            strokeWidth="1.75"
            aria-hidden="true"
          >
            <path d="M10 3L5 8l5 5" />
          </svg>
        </Link>
        <div className="review-title">
          <span className="title">{changeListDetails.data?.summary.title ?? ''}</span>
          <span className="meta">
            {owner}/{repo} #{changeListNumber}
            {changeListDetails.data && ` · ${changeListDetails.data.summary.author.username}`}
          </span>
        </div>
      </header>
      {changeListDetails.isPending && <p className="page-message">Loading…</p>}
      {changeListDetails.error && (
        <p className="page-message">
          {changeListDetails.error instanceof ApiError && changeListDetails.error.status === 404
            ? "This CL doesn't exist, or you can't see it."
            : `Couldn't load this CL. ${changeListDetails.error.message}`}
        </p>
      )}
      {changeListDetails.data && <Description html={changeListDetails.data.descriptionHtml} />}
      {changeListDetails.data && <Timeline changeList={changeListDetails.data} search={search} />}
      {changeListDetails.data?.files && (
        <FileList
          changeList={changeList}
          files={changeListDetails.data.files}
          threads={changeListDetails.data.threads ?? []}
        />
      )}
    </div>
  )
}

/** GitHub has already made this HTML safe, so it's shown as it is. */
function Description({ html }: { html: string }) {
  if (!html.trim()) return <section className="description empty">No description.</section>
  return (
    <section
      className="description"
      aria-label="Description"
      dangerouslySetInnerHTML={{ __html: html }}
    />
  )
}

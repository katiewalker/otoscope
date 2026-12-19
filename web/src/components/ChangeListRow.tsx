import './ChangeListRow.css'
import { Link } from '@tanstack/react-router'
import type { ChangeListSummary } from '../api/client'
import { activityText } from '../viewModels'

export function ChangeListRow({ cl }: { cl: ChangeListSummary }) {
  const { owner, repo, changeListNumber } = cl.changeList
  return (
    <Link
      to="/$owner/$repo/$changeListNumber"
      params={{ owner, repo, changeListNumber }}
      search={cl.reason === 'BACK_FOR_ANOTHER_ROUND' ? { view: 'since-last-review' } : {}}
      className="cl-row"
    >
      <div className="cl-main">
        <span className="cl-title">
          {cl.title}
          {cl.reason === 'NOT_REVIEWED_YET' && <span className="chip">Not started</span>}
        </span>
        <span className="cl-meta">
          {owner}/{repo} #{changeListNumber} · by {cl.author.username} ·{' '}
          {activityText(cl.lastActivity)}
        </span>
      </div>
      <div className="cl-stats">
        <span className="added">+{cl.additions}</span>
        <span className="removed">−{cl.deletions}</span>
        <span>
          {cl.changedFiles} {cl.changedFiles === 1 ? 'file' : 'files'}
        </span>
      </div>
    </Link>
  )
}

import { useInfiniteQuery } from '@tanstack/react-query'
import type { Activity, ChangeListSummary } from './api/client'
import { changeListsQuery } from './api/queries'

export type GroupName = 'BACK_FOR_ANOTHER_ROUND' | 'NOT_REVIEWED_YET'

export interface ChangeListGroupModel {
  reason: GroupName
  title: string
  changeLists: ChangeListSummary[]
  /** "12", or "12+" while more pages could add to it. */
  count: string
}

export type EmptyMessage = 'none' | 'nothing-waiting' | 'no-match'

const GROUPS: { reason: GroupName; title: string }[] = [
  { reason: 'BACK_FOR_ANOTHER_ROUND', title: 'Back for another round' },
  { reason: 'NOT_REVIEWED_YET', title: 'Not reviewed yet' },
]

/** True if the CL's title, owner/repo, or author's username or name contains the text, ignoring case. */
export function matchesSearch(cl: ChangeListSummary, text: string): boolean {
  const q = text.trim().toLowerCase()
  if (!q) return true
  const fields = [
    cl.title,
    `${cl.changeList.owner}/${cl.changeList.repo}`,
    cl.author.username,
    cl.author.name ?? '',
  ]
  return fields.some((f) => f.toLowerCase().includes(q))
}

/**
 * Splits the loaded CLs into the two groups, sorted by last activity, after the search. Empty groups
 * are left out. [more] says whether more pages could still be loaded.
 */
export function groupChangeLists(all: ChangeListSummary[], search: string, more: boolean): {
  groups: ChangeListGroupModel[]
  empty: EmptyMessage
} {
  const shown = all.filter((cl) => matchesSearch(cl, search))
  const groups = GROUPS.map((g) => ({
    ...g,
    changeLists: shown
      .filter((cl) => cl.reason === g.reason)
      .sort((a, b) => Date.parse(b.lastActivity.at) - Date.parse(a.lastActivity.at)),
  }))
    .filter((g) => g.changeLists.length > 0)
    .map((g) => ({ ...g, count: `${g.changeLists.length}${more ? '+' : ''}` }))
  const empty: EmptyMessage =
    all.length === 0 ? (more ? 'none' : 'nothing-waiting') : groups.length === 0 ? 'no-match' : 'none'
  return { groups, empty }
}

const VERBS: Record<Activity['kind'], string> = {
  OPENED: 'opened',
  PUSHED: 'pushed',
  REPLIED: 'replied',
  REVIEW_REQUESTED: 'asked again',
}

/** "pushed 2h ago", "opened 40m ago". */
export function activityText(a: Activity, now: number = Date.now()): string {
  return `${VERBS[a.kind]} ${relativeTime(Date.parse(a.at), now)}`
}

function relativeTime(then: number, now: number): string {
  const s = Math.max(0, Math.round((now - then) / 1000))
  if (s < 60) return 'just now'
  const m = Math.floor(s / 60)
  if (m < 60) return `${m}m ago`
  const h = Math.floor(m / 60)
  if (h < 24) return `${h}h ago`
  const d = Math.floor(h / 24)
  if (d === 1) return 'yesterday'
  if (d < 30) return `${d} days ago`
  return new Date(then).toLocaleDateString(undefined, { day: 'numeric', month: 'short', year: 'numeric' })
}

/**
 * The list screen's view model: groups after the search, their counts, which empty message to show,
 * and whether GitHub found more CLs than its search returns.
 */
export function useChangeListsScreen(search: string) {
  const q = useInfiniteQuery(changeListsQuery)
  const pages = q.data?.pages
  const model = pages && {
    ...groupChangeLists(pages.flatMap((p) => p.changeLists), search, q.hasNextPage),
    searchLimitReached: pages.some((p) => p.searchLimitReached),
  }
  return { ...q, model }
}

import { useInfiniteQuery } from '@tanstack/react-query'
import type { Activity, ChangeListSummary } from './api/client'
import { changeListsQuery } from './api/queries'

export type EmptyMessage = 'none' | 'nothing-waiting' | 'no-match'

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
 * The loaded CLs that match the search, in the order the backend sent them, and how many there are:
 * "12", or "12+" while [more] pages could add to it.
 */
export function filterChangeLists(
  all: ChangeListSummary[],
  search: string,
  more: boolean,
): {
  changeLists: ChangeListSummary[]
  count: string
  empty: EmptyMessage
} {
  const changeLists = all.filter((cl) => matchesSearch(cl, search))
  const empty: EmptyMessage =
    all.length === 0
      ? more
        ? 'none'
        : 'nothing-waiting'
      : changeLists.length === 0
        ? 'no-match'
        : 'none'
  return { changeLists, count: `${changeLists.length}${more ? '+' : ''}`, empty }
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
  return new Date(then).toLocaleDateString(undefined, {
    day: 'numeric',
    month: 'short',
    year: 'numeric',
  })
}

/**
 * The list screen's view model: the CLs after the search, their count, which empty message to show,
 * and whether GitHub found more CLs than its search returns.
 */
export function useChangeListsScreen(search: string) {
  const q = useInfiniteQuery(changeListsQuery)
  const pages = q.data?.pages
  const model = pages && {
    ...filterChangeLists(
      pages.flatMap((p) => p.changeLists),
      search,
      q.hasNextPage,
    ),
    searchLimitReached: pages.some((p) => p.searchLimitReached),
  }
  return {
    model,
    error: q.error,
    isPending: q.isPending,
    hasNextPage: q.hasNextPage,
    fetchNextPage: q.fetchNextPage,
    isFetchingNextPage: q.isFetchingNextPage,
  }
}

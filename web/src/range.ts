/** The part of a review screen's address that picks which commits to show. */
export interface RangeSearch {
  /** A preset that stands for two commits, until the CL opens and they are filled in. */
  view?: 'since-last-review'
  from?: string
  to?: string
}

/** What GetChangeList is asked for. Nothing means the whole PR. */
export type RangeRequest =
  { view?: undefined } | { view: 'SINCE_LAST_REVIEW' } | { view: 'RANGE'; from: string; to: string }

/** Reads the address's query. Anything that doesn't name a range is ignored, giving the whole PR. */
export function parseRangeSearch(raw: Record<string, unknown>): RangeSearch {
  const from = typeof raw.from === 'string' && raw.from ? raw.from : undefined
  const to = typeof raw.to === 'string' && raw.to ? raw.to : undefined
  if (from && to) return { from, to }
  if (raw.view === 'since-last-review') return { view: 'since-last-review' }
  return {}
}

export function rangeRequest(search: RangeSearch): RangeRequest {
  if (search.from && search.to) return { view: 'RANGE', from: search.from, to: search.to }
  if (search.view === 'since-last-review') return { view: 'SINCE_LAST_REVIEW' }
  return {}
}

/**
 * The two commits a preset in the address stands for, once the CL has loaded: from the commit the
 * user last reviewed to the newest commit. Null if the address holds no preset, or the CL can't
 * say yet. Putting these in the address keeps the view still when the author pushes more.
 */
export function presetCommits(
  search: RangeSearch,
  cl: { commits?: { id: string }[]; lastReviewed?: string | null },
): { from: string; to: string } | null {
  if (search.view !== 'since-last-review') return null
  const newest = cl.commits?.at(-1)
  if (!newest || !cl.lastReviewed) return null
  return { from: cl.lastReviewed, to: newest.id }
}

/**
 * The two commits the screen shows: the address's range, or else the whole PR, from the base to the
 * newest commit. Null while the CL can't say.
 */
export function shownRange(
  search: RangeSearch,
  cl: { base?: string; commits?: { id: string }[] },
): { from: string; to: string } | null {
  if (search.from && search.to) return { from: search.from, to: search.to }
  const newest = cl.commits?.at(-1)
  if (!cl.base || !newest) return null
  return { from: cl.base, to: newest.id }
}

/**
 * The range after the user clicks [clicked]: the handle nearer to it moves there, so the handles
 * never cross. Null for a commit outside [commitIds].
 */
export function moveNearerHandle(
  commitIds: string[],
  range: { from: string; to: string },
  clicked: string,
): { from: string; to: string } | null {
  const clickedIndex = commitIds.indexOf(clicked)
  const fromIndex = commitIds.indexOf(range.from)
  const toIndex = commitIds.indexOf(range.to)
  if (clickedIndex < 0 || fromIndex < 0 || toIndex < 0) return null
  const movesLeftHandle = clickedIndex - fromIndex < toIndex - clickedIndex
  return movesLeftHandle ? { from: clicked, to: range.to } : { from: range.from, to: clicked }
}

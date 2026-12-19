import './Timeline.css'
import { useNavigate } from '@tanstack/react-router'
import type { GetChangeListResponse } from '../api/client'
import { moveNearerHandle, shownRange, type RangeSearch } from '../range'
import { CommitTrack, type Mark } from './CommitTrack'
import { RangePresets, type Preset } from './RangePresets'

/** The bar for choosing which commits to review. Choosing changes the address. */
export function Timeline({
  changeList,
  search,
}: {
  changeList: GetChangeListResponse
  search: RangeSearch
}) {
  const navigate = useNavigate()
  const { base, commits, lastReviewed } = changeList
  const newest = commits?.at(-1)
  const range = shownRange(search, changeList)
  if (!base || !commits || !newest || !range) return null

  const marks: Mark[] = [
    { id: base, kind: 'BASE' },
    ...commits.map((commit) => ({ id: commit.id, kind: commit.kind, madeAt: commit.madeAt })),
  ]
  const wholePr = { from: base, to: newest.id }
  const sinceLastReview = lastReviewed ? { from: lastReviewed, to: newest.id } : null
  const selected: Preset | null = isSame(range, wholePr)
    ? 'WHOLE_PR'
    : sinceLastReview && isSame(range, sinceLastReview)
      ? 'SINCE_LAST_REVIEW'
      : null

  return (
    <section className="timeline" aria-label="Timeline">
      <RangePresets
        selected={selected}
        canShowSinceLastReview={sinceLastReview !== null}
        onPick={(preset) => {
          void navigate({
            to: '.',
            search: preset === 'WHOLE_PR' ? {} : (sinceLastReview ?? {}),
          })
        }}
      />
      <CommitTrack
        marks={marks}
        range={range}
        lastReviewed={lastReviewed}
        onPick={(id) => {
          const moved = moveNearerHandle(
            marks.map((mark) => mark.id),
            range,
            id,
          )
          if (moved) void navigate({ to: '.', search: moved })
        }}
      />
    </section>
  )
}

function isSame(a: { from: string; to: string }, b: { from: string; to: string }): boolean {
  return a.from === b.from && a.to === b.to
}

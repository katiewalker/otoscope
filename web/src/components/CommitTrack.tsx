import './CommitTrack.css'

export interface Mark {
  id: string
  kind: 'BASE' | 'COMMIT' | 'MERGE'
  /** When the commit was made, as the API sends it. The base has none. */
  madeAt?: string
}

/**
 * One mark per commit, oldest on the left: a square for a commit and a circle for a merge, with the
 * time on hover. The first mark is the base. Marks in the shown [range] are filled, and a tick
 * sits under [lastReviewed].
 */
export function CommitTrack({
  marks,
  range,
  lastReviewed,
  onPick,
}: {
  marks: Mark[]
  range: { from: string; to: string }
  lastReviewed: string | null | undefined
  onPick: (id: string) => void
}) {
  const fromIndex = marks.findIndex((mark) => mark.id === range.from)
  const toIndex = marks.findIndex((mark) => mark.id === range.to)
  return (
    <ol className="commit-track" aria-label="Commits">
      {marks.map((mark, index) => (
        <li key={mark.id}>
          <button
            type="button"
            className={`mark ${mark.kind === 'MERGE' ? 'merge' : 'commit'}`}
            data-in-range={index >= fromIndex && index <= toIndex}
            data-last-reviewed={mark.id === lastReviewed}
            title={markTitle(mark)}
            aria-label={markTitle(mark)}
            onClick={() => {
              onPick(mark.id)
            }}
          />
        </li>
      ))}
    </ol>
  )
}

function markTitle(mark: Mark): string {
  if (mark.kind === 'BASE') return 'master'
  const time = mark.madeAt ? new Date(mark.madeAt).toLocaleString() : mark.id.slice(0, 7)
  return mark.kind === 'MERGE' ? `Merge, ${time}` : time
}

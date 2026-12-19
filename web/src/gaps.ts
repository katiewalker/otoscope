import type { FileDiff } from './api/client'

/**
 * A run of unchanged lines that the diff leaves out. The same lines are on both sides, so the old
 * line numbers are the new ones shifted by `firstOldLine - firstNewLine`.
 */
export interface Gap {
  firstNewLine: number
  firstOldLine: number
  length: number
}

/** How many of a gap's lines are shown: the first `fromTop`, and the last `fromBottom`. */
export interface Expansion {
  fromTop: number
  fromBottom: number
}

export const EXPANSION_STEP = 10

/**
 * The gaps of a file in order: before the first hunk, between hunks and after the last one, leaving
 * out the empty ones. A file without hunks is one gap of every line.
 */
export function findGaps(file: Pick<FileDiff, 'hunks' | 'lineCount'>): Gap[] {
  const gaps: Gap[] = []
  let newEnd = 0
  let oldEnd = 0
  for (const hunk of file.hunks) {
    const newNumbers = hunk.rows.flatMap((row) => (row.new ? [row.new.number] : []))
    const oldNumbers = hunk.rows.flatMap((row) => (row.old ? [row.old.number] : []))
    // A hunk with a side missing entirely (an added or deleted block) is placed by the other side.
    const length =
      newNumbers.length > 0
        ? Math.min(...newNumbers) - newEnd - 1
        : Math.min(...oldNumbers) - oldEnd - 1
    if (length > 0) gaps.push({ firstNewLine: newEnd + 1, firstOldLine: oldEnd + 1, length })
    newEnd = newNumbers.length > 0 ? Math.max(...newNumbers) : newEnd + length
    oldEnd = oldNumbers.length > 0 ? Math.max(...oldNumbers) : oldEnd + length
  }
  const length = file.lineCount - newEnd
  if (length > 0) gaps.push({ firstNewLine: newEnd + 1, firstOldLine: oldEnd + 1, length })
  return gaps
}

/** The lines of the gap that are still hidden. */
export function hiddenCount(gap: Gap, expansion: Expansion): number {
  return gap.length - expansion.fromTop - expansion.fromBottom
}

/** Shows `count` more lines from one end of the gap, or all of them, never past the gap. */
export function expand(
  gap: Gap,
  expansion: Expansion,
  end: 'top' | 'bottom' | 'all',
  count: number = EXPANSION_STEP,
): Expansion {
  const hidden = hiddenCount(gap, expansion)
  if (end === 'all')
    return { fromTop: expansion.fromTop + hidden, fromBottom: expansion.fromBottom }
  const shown = Math.min(count, hidden)
  return end === 'top'
    ? { fromTop: expansion.fromTop + shown, fromBottom: expansion.fromBottom }
    : { fromTop: expansion.fromTop, fromBottom: expansion.fromBottom + shown }
}

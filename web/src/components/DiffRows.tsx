import './DiffRows.css'
import { useState } from 'react'
import { useWindowVirtualizer } from '@tanstack/react-virtual'
import type { FileDiff, Thread } from '../api/client'
import { ThreadBlock } from './ThreadBlock'

type Row = FileDiff['hunks'][number]['rows'][number]
type Side = 'old' | 'new'

const estimatedRowHeight = 18
const overscanRows = 20

/**
 * The side-by-side diff of one file: old lines on the left, new lines on the right, with each
 * thread under the line it is on. Only the rows near the viewport are in the page, so a file of
 * any length costs the same to show.
 */
export function DiffRows({ hunks, threads }: { hunks: FileDiff['hunks']; threads: Thread[] }) {
  const [table, setTable] = useState<HTMLTableElement | null>(null)
  const rows = hunks.flatMap((hunk) =>
    hunk.rows.map((row, rowIndex) => ({ row, startsHunk: rowIndex === 0 })),
  )
  const scrollMargin = table?.offsetTop ?? 0
  const virtualizer = useWindowVirtualizer({
    count: rows.length,
    estimateSize: () => estimatedRowHeight,
    overscan: overscanRows,
    scrollMargin,
  })
  const virtualRows = virtualizer.getVirtualItems()
  const rowsBefore = virtualRows.length > 0 ? virtualRows[0].start - scrollMargin : 0
  const rowsAfter =
    virtualRows.length > 0
      ? virtualizer.getTotalSize() - (virtualRows[virtualRows.length - 1].end - scrollMargin)
      : 0
  return (
    <table className="diff-rows" ref={setTable}>
      <Spacer height={rowsBefore} />
      {virtualRows.map((virtualRow) => (
        <DiffRow
          key={virtualRow.key}
          index={virtualRow.index}
          row={rows[virtualRow.index].row}
          threads={threads}
          startsHunk={rows[virtualRow.index].startsHunk && virtualRow.index > 0}
          measure={virtualizer.measureElement}
        />
      ))}
      <Spacer height={rowsAfter} />
    </table>
  )
}

function Spacer({ height }: { height: number }) {
  if (height <= 0) return null
  return (
    <tbody aria-hidden="true">
      <tr>
        <td colSpan={4} style={{ height, padding: 0 }} />
      </tr>
    </tbody>
  )
}

function DiffRow({
  index,
  row,
  threads,
  startsHunk,
  measure,
}: {
  index: number
  row: Row
  threads: Thread[]
  startsHunk: boolean
  measure: (element: HTMLTableSectionElement | null) => void
}) {
  return (
    <tbody data-index={index} ref={measure}>
      <tr className={startsHunk ? 'hunk-start' : undefined}>
        <Cell side="old" line={row.old} kind={row.changed ? 'removed' : 'unchanged'} />
        <Cell side="new" line={row.new} kind={row.changed ? 'added' : 'unchanged'} />
      </tr>
      <ThreadRow side="old" line={row.old} threads={threads} />
      <ThreadRow side="new" line={row.new} threads={threads} />
    </tbody>
  )
}

/** A row under a diff line holding the threads on that line, in the half of the table for its side. */
function ThreadRow({ side, line, threads }: { side: Side; line: Row['old']; threads: Thread[] }) {
  if (!line) return null
  const lineThreads = threads.filter(
    (thread) =>
      thread.placement.side === (side === 'old' ? 'OLD' : 'NEW') &&
      thread.placement.line === line.number,
  )
  if (lineThreads.length === 0) return null
  const blocks = (
    <td className={`thread-cell ${side}`} colSpan={2}>
      {lineThreads.map((thread) => (
        <ThreadBlock key={thread.id} thread={thread} />
      ))}
    </td>
  )
  const empty = <td className="thread-cell empty" colSpan={2} />
  return <tr>{side === 'old' ? [blocks, empty] : [empty, blocks]}</tr>
}

function Cell({
  side,
  line,
  kind,
}: {
  side: Side
  line: Row['old']
  kind: 'removed' | 'added' | 'unchanged'
}) {
  if (!line) {
    return (
      <>
        <td className={`line-number ${side}`} />
        <td className={`line-text ${side} empty`} />
      </>
    )
  }
  return (
    <>
      <td className={`line-number ${side} ${kind}`}>{line.number}</td>
      <td className={`line-text ${side} ${kind}`} data-side={side} data-line={line.number}>
        {line.text}
      </td>
    </>
  )
}

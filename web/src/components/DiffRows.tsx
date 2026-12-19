import './DiffRows.css'
import { useState } from 'react'
import { useWindowVirtualizer } from '@tanstack/react-virtual'
import type { FileDiff } from '../api/client'

type Row = FileDiff['hunks'][number]['rows'][number]

const estimatedRowHeight = 18
const overscanRows = 20

/**
 * The side-by-side diff of one file: old lines on the left, new lines on the right. Only the rows
 * near the viewport are in the page, so a file of any length costs the same to show.
 */
export function DiffRows({ hunks }: { hunks: FileDiff['hunks'] }) {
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
      <tbody>
        <Spacer height={rowsBefore} />
        {virtualRows.map((virtualRow) => (
          <DiffRow
            key={virtualRow.key}
            index={virtualRow.index}
            row={rows[virtualRow.index].row}
            startsHunk={rows[virtualRow.index].startsHunk && virtualRow.index > 0}
            measure={virtualizer.measureElement}
          />
        ))}
        <Spacer height={rowsAfter} />
      </tbody>
    </table>
  )
}

function Spacer({ height }: { height: number }) {
  if (height <= 0) return null
  return (
    <tr aria-hidden="true">
      <td colSpan={4} style={{ height, padding: 0 }} />
    </tr>
  )
}

function DiffRow({
  index,
  row,
  startsHunk,
  measure,
}: {
  index: number
  row: Row
  startsHunk: boolean
  measure: (element: HTMLTableRowElement | null) => void
}) {
  return (
    <tr data-index={index} ref={measure} className={startsHunk ? 'hunk-start' : undefined}>
      <Cell side="old" line={row.old} kind={row.changed ? 'removed' : 'unchanged'} />
      <Cell side="new" line={row.new} kind={row.changed ? 'added' : 'unchanged'} />
    </tr>
  )
}

function Cell({
  side,
  line,
  kind,
}: {
  side: 'old' | 'new'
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

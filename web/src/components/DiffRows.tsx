import './DiffRows.css'
import type { FileDiff, Thread } from '../api/client'
import { ThreadBlock } from './ThreadBlock'

type Row = FileDiff['hunks'][number]['rows'][number]
type Side = 'old' | 'new'

/**
 * The side-by-side diff of one file: old lines on the left, new lines on the right, with each
 * thread under the line it is on.
 */
export function DiffRows({ hunks, threads }: { hunks: FileDiff['hunks']; threads: Thread[] }) {
  return (
    <table className="diff-rows">
      {hunks.map((hunk, hunkIndex) => (
        <tbody key={hunkIndex}>
          {hunk.rows.map((row, rowIndex) => (
            <DiffRow key={rowIndex} row={row} threads={threads} />
          ))}
        </tbody>
      ))}
    </table>
  )
}

function DiffRow({ row, threads }: { row: Row; threads: Thread[] }) {
  return (
    <>
      <tr>
        <Cell side="old" line={row.old} kind={row.changed ? 'removed' : 'unchanged'} />
        <Cell side="new" line={row.new} kind={row.changed ? 'added' : 'unchanged'} />
      </tr>
      <ThreadRow side="old" line={row.old} threads={threads} />
      <ThreadRow side="new" line={row.new} threads={threads} />
    </>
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

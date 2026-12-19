import './DiffRows.css'
import type { FileDiff } from '../api/client'

type Row = FileDiff['hunks'][number]['rows'][number]

/** The side-by-side diff of one file: old lines on the left, new lines on the right. */
export function DiffRows({ hunks }: { hunks: FileDiff['hunks'] }) {
  return (
    <table className="diff-rows">
      {hunks.map((hunk, hunkIndex) => (
        <tbody key={hunkIndex}>
          {hunk.rows.map((row, rowIndex) => (
            <DiffRow key={rowIndex} row={row} />
          ))}
        </tbody>
      ))}
    </table>
  )
}

function DiffRow({ row }: { row: Row }) {
  return (
    <tr>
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

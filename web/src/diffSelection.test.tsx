import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { DiffRows } from './components/DiffRows'
import { selectionInDiff, type DiffContext } from './diffSelection'

const context: DiffContext = { path: 'src/upload.ts', oldCommit: 'old123', newCommit: 'new456' }

const hunks = [
  {
    rows: [
      {
        changed: true,
        old: { number: 10, text: 'return send(file)' },
        new: { number: 12, text: 'return retry(() => send(file))' },
      },
      {
        changed: false,
        old: { number: 11, text: 'const retryCount = 3' },
        new: { number: 13, text: 'const retryCount = 3' },
      },
    ],
  },
]

function lineText(side: 'old' | 'new', line: number) {
  const cell = document.querySelector(`td[data-side="${side}"][data-line="${line}"]`)
  return cell?.firstChild as Text
}

function select(start: Text, startOffset: number, end: Text, endOffset: number) {
  const range = document.createRange()
  range.setStart(start, startOffset)
  range.setEnd(end, endOffset)
  const selection = window.getSelection()
  selection?.removeAllRanges()
  selection?.addRange(range)
  return selection
}

describe('selectionInDiff', () => {
  it('Give the columns and text of a selection on the new side', () => {
    render(<DiffRows hunks={hunks} threads={[]} />)

    const selection = select(lineText('new', 12), 7, lineText('new', 12), 12)

    expect(selectionInDiff(selection, context)).toEqual({
      path: 'src/upload.ts',
      side: 'NEW',
      commit: 'new456',
      line: 12,
      columns: [7, 12],
      selectedText: 'retry',
    })
  })

  it('Give the old commit and old line number for a selection on the old side', () => {
    render(<DiffRows hunks={hunks} threads={[]} />)

    const selection = select(lineText('old', 10), 7, lineText('old', 10), 11)

    expect(selectionInDiff(selection, context)).toEqual({
      path: 'src/upload.ts',
      side: 'OLD',
      commit: 'old123',
      line: 10,
      columns: [7, 11],
      selectedText: 'send',
    })
  })

  it('Count columns from the start of the line for a selection of the whole line', () => {
    render(<DiffRows hunks={hunks} threads={[]} />)

    const selection = select(lineText('old', 10), 0, lineText('old', 10), 17)

    expect(selectionInDiff(selection, context)?.columns).toEqual([0, 17])
  })

  it('Give nothing for a selection across two lines', () => {
    render(<DiffRows hunks={hunks} threads={[]} />)
    const selection = select(lineText('new', 12), 7, lineText('new', 13), 5)

    expect(selection?.toString()).not.toBe('')
    expect(selectionInDiff(selection, context)).toBeNull()
  })

  it('Give nothing for a selection across the old and new side of a line', () => {
    render(<DiffRows hunks={hunks} threads={[]} />)
    const selection = select(lineText('old', 10), 7, lineText('new', 12), 12)

    expect(selectionInDiff(selection, context)).toBeNull()
  })

  it('Give nothing when no text is selected', () => {
    render(<DiffRows hunks={hunks} threads={[]} />)
    const selection = select(lineText('old', 10), 3, lineText('old', 10), 3)

    expect(selectionInDiff(selection, context)).toBeNull()
    expect(selectionInDiff(null, context)).toBeNull()
  })

  it('Give nothing for a selection outside the diff', () => {
    render(
      <>
        <p>Outside</p>
        <DiffRows hunks={hunks} threads={[]} />
      </>,
    )
    const selection = select(
      screen.getByText('Outside').firstChild as Text,
      0,
      screen.getByText('Outside').firstChild as Text,
      3,
    )

    expect(selectionInDiff(selection, context)).toBeNull()
  })
})

import type { Side } from './api/client'

/** The part of a diff line the user selected, in the terms SaveDraft takes. */
export interface DiffSelection {
  path: string
  side: Side
  commit: string
  line: number
  /** Start (inclusive) and end (exclusive) of the selected text in the line, counted from 0. */
  columns: [number, number]
  selectedText: string
}

/** Which file the diff shows, and the commit each side of it is at. */
export interface DiffContext {
  path: string
  oldCommit: string
  newCommit: string
}

/**
 * Turns the browser's text selection into where a comment on it goes. Gives null when nothing is
 * selected, or the selection isn't inside the text of one line on one side of the diff: a
 * selection across lines or across both sides can't become one comment.
 */
export function selectionInDiff(
  selection: Selection | null,
  context: DiffContext,
): DiffSelection | null {
  if (!selection || selection.rangeCount === 0 || selection.isCollapsed) return null
  const range = selection.getRangeAt(0)
  const cell = lineTextCellOf(range.startContainer)
  if (!cell || cell !== lineTextCellOf(range.endContainer)) return null

  const side = cell.dataset.side === 'old' ? 'OLD' : 'NEW'
  const start = columnOf(cell, range.startContainer, range.startOffset)
  const end = columnOf(cell, range.endContainer, range.endOffset)
  return {
    path: context.path,
    side,
    commit: side === 'OLD' ? context.oldCommit : context.newCommit,
    line: Number(cell.dataset.line),
    columns: [start, end],
    selectedText: range.toString(),
  }
}

function lineTextCellOf(node: Node): HTMLElement | null {
  const element = node instanceof Element ? node : node.parentElement
  return element?.closest<HTMLElement>('td.line-text[data-line]') ?? null
}

function columnOf(cell: HTMLElement, container: Node, offset: number): number {
  const beforePoint = document.createRange()
  beforePoint.selectNodeContents(cell)
  beforePoint.setEnd(container, offset)
  return beforePoint.toString().length
}

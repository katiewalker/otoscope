import { describe, expect, it } from 'vitest'
import type { FileDiff } from './api/client'
import { expand, findGaps, hiddenCount } from './gaps'

type Row = FileDiff['hunks'][number]['rows'][number]

describe('findGaps', () => {
  it('Find the gaps before, between and after the hunks, with their old line numbers', () => {
    const hunks = [
      hunk(unchanged(9, 9), changed(10, 10), unchanged(11, 11)),
      hunk(unchanged(40, 40), added(41), unchanged(41, 42)),
    ]

    const gaps = findGaps({ hunks, lineCount: 60 })

    expect(gaps).toEqual([
      { firstNewLine: 1, firstOldLine: 1, length: 8 },
      { firstNewLine: 12, firstOldLine: 12, length: 28 },
      { firstNewLine: 43, firstOldLine: 42, length: 18 },
    ])
  })

  it('Leave out the gaps with no lines, at the start and the end of the file', () => {
    const hunks = [hunk(unchanged(1, 1), changed(2, 2), unchanged(3, 3))]

    const gaps = findGaps({ hunks, lineCount: 3 })

    expect(gaps).toEqual([])
  })

  it('Offset old lines by the lines the earlier hunks removed', () => {
    const hunks = [hunk(removed(5), removed(6)), hunk(unchanged(20, 18))]

    const gaps = findGaps({ hunks, lineCount: 25 })

    expect(gaps).toEqual([
      { firstNewLine: 1, firstOldLine: 1, length: 4 },
      { firstNewLine: 5, firstOldLine: 7, length: 13 },
      { firstNewLine: 19, firstOldLine: 21, length: 7 },
    ])
  })

  it('Place a hunk with only added lines by the new side', () => {
    const hunks = [hunk(added(4), added(5))]

    const gaps = findGaps({ hunks, lineCount: 10 })

    expect(gaps).toEqual([
      { firstNewLine: 1, firstOldLine: 1, length: 3 },
      { firstNewLine: 6, firstOldLine: 4, length: 5 },
    ])
  })

  it('Make a file with no hunks one gap of every line', () => {
    const gaps = findGaps({ hunks: [], lineCount: 12 })

    expect(gaps).toEqual([{ firstNewLine: 1, firstOldLine: 1, length: 12 }])
  })
})

describe('expand', () => {
  const gap = { firstNewLine: 1, firstOldLine: 1, length: 25 }
  const nothingShown = { fromTop: 0, fromBottom: 0 }

  it('Show 10 more lines from the top of the gap', () => {
    const expansion = expand(gap, nothingShown, 'top')

    expect(expansion).toEqual({ fromTop: 10, fromBottom: 0 })
  })

  it('Show 10 more lines from the bottom of the gap', () => {
    const expansion = expand(gap, { fromTop: 10, fromBottom: 0 }, 'bottom')

    expect(expansion).toEqual({ fromTop: 10, fromBottom: 10 })
  })

  it('Stop at the lines that are left when fewer than 10 are hidden', () => {
    const expansion = expand(gap, { fromTop: 10, fromBottom: 10 }, 'top')

    expect(expansion).toEqual({ fromTop: 15, fromBottom: 10 })
    expect(hiddenCount(gap, expansion)).toBe(0)
  })

  it('Show every hidden line when asked for all', () => {
    const expansion = expand(gap, { fromTop: 3, fromBottom: 4 }, 'all')

    expect(hiddenCount(gap, expansion)).toBe(0)
  })
})

function hunk(...rows: Row[]) {
  return { rows }
}

function unchanged(oldNumber: number, newNumber: number): Row {
  return { changed: false, old: line(oldNumber), new: line(newNumber) }
}

function changed(oldNumber: number, newNumber: number): Row {
  return { changed: true, old: line(oldNumber), new: line(newNumber) }
}

function added(newNumber: number): Row {
  return { changed: true, new: line(newNumber) }
}

function removed(oldNumber: number): Row {
  return { changed: true, old: line(oldNumber) }
}

function line(number: number) {
  return { number, text: `line ${number}` }
}

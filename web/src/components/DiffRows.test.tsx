import { render, screen } from '@testing-library/react'
import { beforeAll, describe, expect, it } from 'vitest'
import { DiffRows } from './DiffRows'

function hunkOfLines(count: number) {
  return {
    rows: Array.from({ length: count }, (_, index) => ({
      changed: false,
      old: { number: index + 1, text: `line ${index + 1}` },
      new: { number: index + 1, text: `line ${index + 1}` },
    })),
  }
}

describe('DiffRows', () => {
  beforeAll(() => {
    // jsdom does no layout, so give every element the height of one line.
    Object.defineProperty(HTMLElement.prototype, 'offsetHeight', { value: 18, configurable: true })
  })

  it('keeps the rows in the page bounded for a long file', () => {
    render(<DiffRows hunks={[hunkOfLines(5000)]} threads={[]} />)
    const rendered = document.querySelectorAll('tbody[data-index]').length
    expect(rendered).toBeGreaterThan(0)
    expect(rendered).toBeLessThan(200)
    expect(screen.getAllByText('line 1').length).toBeGreaterThan(0)
  })

  it('shows every row of a short file', () => {
    render(<DiffRows hunks={[hunkOfLines(3)]} threads={[]} />)
    expect(document.querySelectorAll('tbody[data-index]')).toHaveLength(3)
  })
})

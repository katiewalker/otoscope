import { describe, expect, it } from 'vitest'
import { parseRangeSearch, presetCommits, rangeRequest } from './range'

describe('parseRangeSearch', () => {
  it('reads a range', () => {
    expect(parseRangeSearch({ from: 'a1', to: 'b2' })).toEqual({ from: 'a1', to: 'b2' })
  })

  it('reads the since-last-review preset', () => {
    expect(parseRangeSearch({ view: 'since-last-review' })).toEqual({ view: 'since-last-review' })
  })

  it('ignores half a range and unknown views', () => {
    expect(parseRangeSearch({ from: 'a1' })).toEqual({})
    expect(parseRangeSearch({ view: 'bogus' })).toEqual({})
  })

  it('prefers the commits when both are given', () => {
    expect(parseRangeSearch({ view: 'since-last-review', from: 'a1', to: 'b2' })).toEqual({
      from: 'a1',
      to: 'b2',
    })
  })
})

describe('rangeRequest', () => {
  it('asks for the whole PR when the address names nothing', () => {
    expect(rangeRequest({})).toEqual({})
  })

  it('asks for a range', () => {
    expect(rangeRequest({ from: 'a1', to: 'b2' })).toEqual({
      view: 'RANGE',
      from: 'a1',
      to: 'b2',
    })
  })
})

describe('presetCommits', () => {
  const cl = { commits: [{ id: 'c1' }, { id: 'c2' }, { id: 'c3' }], lastReviewed: 'c1' }

  it('turns since-last-review into the last reviewed and newest commits', () => {
    expect(presetCommits({ view: 'since-last-review' }, cl)).toEqual({ from: 'c1', to: 'c3' })
  })

  it('leaves other addresses alone', () => {
    expect(presetCommits({}, cl)).toBeNull()
    expect(presetCommits({ from: 'c1', to: 'c2' }, cl)).toBeNull()
  })

  it('waits until the CL can say', () => {
    expect(presetCommits({ view: 'since-last-review' }, {})).toBeNull()
    expect(presetCommits({ view: 'since-last-review' }, { ...cl, lastReviewed: null })).toBeNull()
  })
})

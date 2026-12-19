import { describe, expect, it } from 'vitest'
import {
  moveNearerHandle,
  parseRangeSearch,
  presetCommits,
  rangeRequest,
  shownRange,
} from './range'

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

describe('shownRange', () => {
  const changeList = { base: 'c0', commits: [{ id: 'c1' }, { id: 'c2' }] }

  it('shows the whole PR, from the base to the newest commit, when the address names no range', () => {
    expect(shownRange({}, changeList)).toEqual({ from: 'c0', to: 'c2' })
  })

  it('shows the range in the address', () => {
    expect(shownRange({ from: 'c1', to: 'c1' }, changeList)).toEqual({ from: 'c1', to: 'c1' })
  })

  it('has no range until the CL has a base and commits', () => {
    expect(shownRange({}, { commits: [{ id: 'c1' }] })).toBeNull()
    expect(shownRange({}, { base: 'c0', commits: [] })).toBeNull()
  })
})

describe('moveNearerHandle', () => {
  const commitIds = ['c0', 'c1', 'c2', 'c3', 'c4']

  it('moves the left handle when the click is nearer to it', () => {
    expect(moveNearerHandle(commitIds, { from: 'c0', to: 'c4' }, 'c1')).toEqual({
      from: 'c1',
      to: 'c4',
    })
  })

  it('moves the right handle when the click is nearer to it', () => {
    expect(moveNearerHandle(commitIds, { from: 'c0', to: 'c4' }, 'c3')).toEqual({
      from: 'c0',
      to: 'c3',
    })
  })

  it('moves the right handle when the click is halfway between the handles', () => {
    expect(moveNearerHandle(commitIds, { from: 'c0', to: 'c4' }, 'c2')).toEqual({
      from: 'c0',
      to: 'c2',
    })
  })

  it('moves the right handle for a click beyond it', () => {
    expect(moveNearerHandle(commitIds, { from: 'c1', to: 'c2' }, 'c4')).toEqual({
      from: 'c1',
      to: 'c4',
    })
  })

  it('does nothing for a commit that is not on the timeline', () => {
    expect(moveNearerHandle(commitIds, { from: 'c0', to: 'c4' }, 'elsewhere')).toBeNull()
  })
})

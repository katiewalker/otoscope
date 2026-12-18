import { describe, expect, it } from 'vitest'
import type { ChangeListSummary } from './api/client'
import { activityText, groupChangeLists, matchesSearch } from './viewModels'

describe('matchesSearch', () => {
  const retryCl = cl(1, {
    changeList: { owner: 'acme', repo: 'widgets', changeListNumber: 1 },
    title: 'Retry failed uploads',
    author: { username: 'sam-author', name: 'Sam Ortega', avatarUrl: '' },
  })

  it.each([
    ['match every CL when the search is empty', ''],
    ['match the title, ignoring case', 'RETRY'],
    ['match the owner/repo', 'acme/wid'],
    ["match the author's username", 'sam-a'],
    ["match the author's name, ignoring case", 'ortega'],
  ])('%s', (_, search) => {
    const matched = matchesSearch(retryCl, search)

    expect(matched).toBe(true)
  })

  it("don't match a search that's in none of those", () => {
    const matched = matchesSearch(retryCl, 'nope')

    expect(matched).toBe(false)
  })
})

describe('groupChangeLists', () => {
  const openedDec1 = cl(1, { lastActivity: { kind: 'OPENED', at: '2026-12-01T00:00:00Z' } })
  const openedDec3 = cl(2, { lastActivity: { kind: 'OPENED', at: '2026-12-03T00:00:00Z' }, title: 'Fix Safari' })
  const backDec2 = cl(3, { reason: 'BACK_FOR_ANOTHER_ROUND', lastActivity: { kind: 'PUSHED', at: '2026-12-02T00:00:00Z' } })
  const all = [openedDec1, openedDec3, backDec2]

  it('put "Back for another round" first, and sort each group by latest activity', () => {
    const { groups, empty } = groupChangeLists(all, '', false)

    expect(empty).toBe('none')
    expect(groups.map((g) => [g.title, g.changeLists])).toEqual([
      ['Back for another round', [backDec2]],
      ['Not reviewed yet', [openedDec3, openedDec1]],
    ])
  })

  it('hide the groups a search leaves empty, so their counts disappear too', () => {
    const { groups } = groupChangeLists(all, 'safari', false)

    expect(groups.map((g) => [g.title, g.changeLists])).toEqual([['Not reviewed yet', [openedDec3]]])
  })

  it('say "nothing waiting" when there are no CLs, and "no match" when the search matches none', () => {
    const noCls = groupChangeLists([], '', false)
    const noMatch = groupChangeLists(all, 'zzz', false)

    expect(noCls.empty).toBe('nothing-waiting')
    expect(noMatch.empty).toBe('no-match')
  })

  it('count each group, with a "+" while more pages could add to it', () => {
    const allLoaded = groupChangeLists(all, '', false)
    const moreToLoad = groupChangeLists(all, '', true)

    expect(allLoaded.groups.map((g) => g.count)).toEqual(['1', '2'])
    expect(moreToLoad.groups.map((g) => g.count)).toEqual(['1+', '2+'])
  })

  it('don\'t say "nothing waiting" while more pages could still have CLs', () => {
    const { empty } = groupChangeLists([], '', true)

    expect(empty).toBe('none')
  })
})

describe('activityText', () => {
  const now = Date.parse('2026-12-03T12:00:00Z')

  it.each([
    ['say minutes ago for under an hour', { kind: 'OPENED', at: '2026-12-03T11:20:00Z' }, 'opened 40m ago'],
    ['say hours ago for earlier today', { kind: 'PUSHED', at: '2026-12-03T10:00:00Z' }, 'pushed 2h ago'],
    ['say yesterday for the day before', { kind: 'REPLIED', at: '2026-12-02T10:00:00Z' }, 'replied yesterday'],
    ['say days ago for older activity, and "asked again" for a review request', { kind: 'REVIEW_REQUESTED', at: '2026-11-30T10:00:00Z' }, 'asked again 3 days ago'],
  ] as const)('%s', (_, activity, expected) => {
    const text = activityText(activity, now)

    expect(text).toBe(expected)
  })
})

/** CL number [n], not reviewed yet; [over] sets the fields a test is about. */
function cl(n: number, over: Partial<ChangeListSummary> = {}): ChangeListSummary {
  return {
    changeList: { owner: 'acme', repo: 'widgets', changeListNumber: n },
    title: `CL ${n}`,
    author: { username: 'sam-author', name: 'Sam Ortega', avatarUrl: '' },
    reason: 'NOT_REVIEWED_YET',
    lastActivity: { kind: 'OPENED', at: '2026-12-01T00:00:00Z' },
    additions: 1, deletions: 1, changedFiles: 1,
    ...over,
  }
}

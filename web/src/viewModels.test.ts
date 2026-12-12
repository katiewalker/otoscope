import { describe, expect, it } from 'vitest'
import type { ChangeListSummary } from './api/client'
import { activityText, groupChangeLists, matchesSearch } from './viewModels'

const cl = (n: number, over: Partial<ChangeListSummary> = {}): ChangeListSummary => ({
  changeList: { owner: 'katiewalker', repo: 'otoscope', changeListNumber: n },
  title: `CL ${n}`,
  author: { username: 'katiewalker-agent', name: 'Agent Smith', avatarUrl: '' },
  reason: 'NOT_REVIEWED_YET',
  lastActivity: { kind: 'OPENED', at: '2026-12-01T00:00:00Z' },
  additions: 1, deletions: 1, changedFiles: 1,
  ...over,
})

describe('matchesSearch', () => {
  const c = cl(1, { title: 'Retry failed uploads' })
  it.each([
    ['', true], ['RETRY', true], ['katiewalker/otos', true], ['agent', true], ['smith', true], ['nope', false],
  ])('%s -> %s', (q, want) => expect(matchesSearch(c, q)).toBe(want))
})

describe('groupChangeLists', () => {
  const all = [
    cl(1, { lastActivity: { kind: 'OPENED', at: '2026-12-01T00:00:00Z' } }),
    cl(2, { lastActivity: { kind: 'OPENED', at: '2026-12-03T00:00:00Z' }, title: 'Fix Safari' }),
    cl(3, { reason: 'BACK_FOR_ANOTHER_ROUND', lastActivity: { kind: 'PUSHED', at: '2026-12-02T00:00:00Z' } }),
  ]
  it('groups, orders back-for-another-round first, sorts by activity', () => {
    const { groups, empty } = groupChangeLists(all, '')
    expect(empty).toBe('none')
    expect(groups.map((g) => [g.title, g.changeLists.map((c) => c.changeList.changeListNumber)])).toEqual([
      ['Back for another round', [3]],
      ['Not reviewed yet', [2, 1]],
    ])
  })
  it('hides groups the search empties and counts follow', () => {
    const { groups } = groupChangeLists(all, 'safari')
    expect(groups).toHaveLength(1)
    expect(groups[0].changeLists).toHaveLength(1)
  })
  it('says which empty message', () => {
    expect(groupChangeLists([], '').empty).toBe('nothing-waiting')
    expect(groupChangeLists(all, 'zzz').empty).toBe('no-match')
  })
})

describe('activityText', () => {
  const now = Date.parse('2026-12-03T12:00:00Z')
  it('formats', () => {
    expect(activityText({ kind: 'PUSHED', at: '2026-12-03T10:00:00Z' }, now)).toBe('pushed 2h ago')
    expect(activityText({ kind: 'OPENED', at: '2026-12-03T11:20:00Z' }, now)).toBe('opened 40m ago')
    expect(activityText({ kind: 'REPLIED', at: '2026-12-02T10:00:00Z' }, now)).toBe('replied yesterday')
    expect(activityText({ kind: 'REVIEW_REQUESTED', at: '2026-11-30T10:00:00Z' }, now)).toBe('asked again 3 days ago')
  })
})

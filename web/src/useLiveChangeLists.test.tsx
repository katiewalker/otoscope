import { QueryClient, QueryClientProvider, type InfiniteData } from '@tanstack/react-query'
import { act, renderHook } from '@testing-library/react'
import type { ReactNode } from 'react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { ChangeListSummary } from './api/client'
import { changeListsQuery } from './api/queries'
import type { components } from './api/schema'
import { useLiveChangeLists } from './useLiveChangeLists'

type ListPages = InfiniteData<components['schemas']['ListChangeListsResponse'], string | undefined>

describe('useLiveChangeLists', () => {
  beforeEach(() => {
    FakeEventSource.instances = []
    vi.stubGlobal('EventSource', FakeEventSource)
  })

  it('Opens one stream to WatchChanges and closes it when the screen goes away', () => {
    const { unmount } = mountWith(listOf([summary(1)]))

    unmount()

    expect(FakeEventSource.instances.map((source) => source.url)).toEqual(['/api/WatchChanges'])
    expect(FakeEventSource.instances[0]?.closed).toBe(true)
  })

  it('Adds a CL that arrives to the top of the list', () => {
    const { queryClient, source } = mountWith(listOf([summary(1), summary(2)]))

    act(() => {
      source.emit('ChangeListUpdated', { summary: summary(3) })
    })

    expect(numbersIn(queryClient)).toEqual([3, 1, 2])
  })

  it('Moves a CL that changed to the top without listing it twice', () => {
    const { queryClient, source } = mountWith(listOf([summary(1), summary(2)]))

    act(() => {
      source.emit('ChangeListUpdated', { summary: summary(2, 'Changed title') })
    })

    expect(numbersIn(queryClient)).toEqual([2, 1])
    expect(
      queryClient.getQueryData<ListPages>(changeListsQuery.queryKey)?.pages[0]?.changeLists[0]
        ?.title,
    ).toBe('Changed title')
  })

  it('Takes a CL that moved up from a later page off that page', () => {
    const { queryClient, source } = mountWith(listOf([summary(1)], [summary(2)]))

    act(() => {
      source.emit('ChangeListUpdated', { summary: summary(2) })
    })

    expect(
      queryClient.getQueryData<ListPages>(changeListsQuery.queryKey)?.pages[1]?.changeLists,
    ).toEqual([])
    expect(numbersIn(queryClient)).toEqual([2, 1])
  })

  it('Drops a CL that left the list', () => {
    const { queryClient, source } = mountWith(listOf([summary(1), summary(2)]))

    act(() => {
      source.emit('ChangeListRemoved', { changeList: summary(1).changeList })
    })

    expect(numbersIn(queryClient)).toEqual([2])
  })

  it('Marks the list stale when the backend says too much was missed', () => {
    const { queryClient, source } = mountWith(listOf([summary(1)]))

    act(() => {
      source.emit('ReloadNeeded', {})
    })

    expect(queryClient.getQueryState(changeListsQuery.queryKey)?.isInvalidated).toBe(true)
  })

  it('Reloads the list when the stream reconnects before any message gave it an ID', () => {
    const { queryClient, source } = mountWith(listOf([summary(1)]))
    act(() => {
      source.open()
    })
    expect(queryClient.getQueryState(changeListsQuery.queryKey)?.isInvalidated).toBe(false)

    act(() => {
      source.open()
    })

    expect(queryClient.getQueryState(changeListsQuery.queryKey)?.isInvalidated).toBe(true)
  })

  it('Leaves the list alone when the stream reconnects after a message gave it an ID', () => {
    const { queryClient, source } = mountWith(listOf([summary(1)]))
    act(() => {
      source.open()
      source.emit('ChangeListUpdated', { summary: summary(2) })
    })

    act(() => {
      source.open()
    })

    expect(queryClient.getQueryState(changeListsQuery.queryKey)?.isInvalidated).toBe(false)
  })
})

function mountWith(pages: ListPages) {
  const queryClient = new QueryClient()
  queryClient.setQueryData(changeListsQuery.queryKey, pages)
  const wrapper = ({ children }: { children: ReactNode }) => (
    <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>
  )
  const { unmount } = renderHook(
    () => {
      useLiveChangeLists()
    },
    { wrapper },
  )
  const source = FakeEventSource.instances[0]
  return { queryClient, source, unmount }
}

function listOf(...pages: ChangeListSummary[][]): ListPages {
  return {
    pages: pages.map((changeLists) => ({ changeLists, searchLimitReached: false })),
    pageParams: pages.map(() => undefined),
  }
}

function numbersIn(queryClient: QueryClient) {
  return queryClient
    .getQueryData<ListPages>(changeListsQuery.queryKey)
    ?.pages.flatMap((page) => page.changeLists)
    .map((changeList) => changeList.changeList.changeListNumber)
}

function summary(changeListNumber: number, title = `CL ${changeListNumber}`): ChangeListSummary {
  return {
    changeList: { owner: 'acme', repo: 'widgets', changeListNumber },
    title,
    author: { username: 'sam-author', avatarUrl: '' },
    reason: 'NOT_REVIEWED_YET',
    lastActivity: { kind: 'PUSHED', at: '2026-12-01T00:00:00Z' },
    additions: 1,
    deletions: 1,
    changedFiles: 1,
  }
}

/** Stands in for the browser's EventSource, which jsdom doesn't have. */
class FakeEventSource {
  static instances: FakeEventSource[] = []
  closed = false
  private listeners = new Map<string, ((event: MessageEvent<string>) => void)[]>()

  constructor(public url: string) {
    FakeEventSource.instances.push(this)
  }

  addEventListener(name: string, listener: (event: MessageEvent<string>) => void) {
    this.listeners.set(name, [...(this.listeners.get(name) ?? []), listener])
  }

  close() {
    this.closed = true
  }

  open() {
    this.deliver('open', '')
  }

  emit(name: string, data: object) {
    this.deliver(name, JSON.stringify(data))
  }

  private deliver(name: string, data: string) {
    for (const listener of this.listeners.get(name) ?? []) {
      listener(new MessageEvent(name, { data }))
    }
  }
}

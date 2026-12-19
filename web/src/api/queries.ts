import { infiniteQueryOptions, keepPreviousData, queryOptions } from '@tanstack/react-query'
import type { RangeRequest } from '../range'
import { api, unwrap, type ChangeListRef } from './client'

// Every API result lives in the TanStack Query cache, keyed by the call and what it took.

export const viewerQuery = queryOptions({
  queryKey: ['GetViewer'],
  queryFn: () => unwrap(api.GET('/GetViewer')),
  staleTime: Infinity,
})

/** The CL list, a page at a time: each page's resumeToken fetches the one after it. */
export const changeListsQuery = infiniteQueryOptions({
  queryKey: ['ListChangeLists'],
  queryFn: ({ pageParam }) =>
    unwrap(api.GET('/ListChangeLists', { params: { query: { resumeToken: pageParam } } })),
  initialPageParam: undefined as string | undefined,
  getNextPageParam: (last) => last.resumeToken ?? undefined,
})

/** The CL as seen through [range], which is the whole PR when it names nothing. */
export const changeListQuery = (changeList: ChangeListRef, range: RangeRequest = {}) =>
  queryOptions({
    queryKey: ['GetChangeList', changeList, range],
    queryFn: () =>
      unwrap(api.GET('/GetChangeList', { params: { query: { ...changeList, ...range } } })),
    placeholderData: keepPreviousData,
  })

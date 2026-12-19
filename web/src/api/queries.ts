import { infiniteQueryOptions, queryOptions } from '@tanstack/react-query'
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

export const changeListQuery = (changeList: ChangeListRef) =>
  queryOptions({
    queryKey: ['GetChangeList', changeList],
    queryFn: () => unwrap(api.GET('/GetChangeList', { params: { query: changeList } })),
  })

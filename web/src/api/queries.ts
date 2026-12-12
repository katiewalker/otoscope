import { queryOptions } from '@tanstack/react-query'
import { api, unwrap } from './client'

// Every API result lives in the TanStack Query cache, keyed by the call and what it took.

export const viewerQuery = queryOptions({
  queryKey: ['GetViewer'],
  queryFn: () => unwrap(api.GET('/GetViewer')),
  staleTime: Infinity,
})

export const changeListsQuery = queryOptions({
  queryKey: ['ListChangeLists'],
  queryFn: () => unwrap(api.POST('/ListChangeLists', { body: {} })),
})

import { createRootRouteWithContext, createRoute, createRouter, Outlet } from '@tanstack/react-router'
import type { QueryClient } from '@tanstack/react-query'
import { ListScreen } from './screens/ListScreen'
import { ReviewScreen } from './screens/ReviewScreen'

export type ReviewView = 'whole-pr' | 'since-last-review'

export interface ReviewSearch {
  from?: string
  to?: string
  view?: ReviewView
}

const rootRoute = createRootRouteWithContext<{ queryClient: QueryClient }>()({
  component: () => <Outlet />,
})

const listRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/',
  component: ListScreen,
})

const commitId = (v: unknown) => (typeof v === 'string' && /^[0-9a-f]{7,40}$/i.test(v) ? v : undefined)

export const reviewRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/$owner/$repo/$changeListNumber',
  params: {
    parse: (p) => ({ owner: p.owner, repo: p.repo, changeListNumber: Number(p.changeListNumber) }),
    stringify: (p) => ({ owner: p.owner, repo: p.repo, changeListNumber: String(p.changeListNumber) }),
  },
  validateSearch: (s: Record<string, unknown>): ReviewSearch => {
    const from = commitId(s.from)
    const to = commitId(s.to)
    if (from && to) return { from, to }
    if (s.view === 'since-last-review' || s.view === 'whole-pr') return { view: s.view }
    return {}
  },
  component: ReviewScreen,
})

const routeTree = rootRoute.addChildren([listRoute, reviewRoute])

export function makeRouter(queryClient: QueryClient) {
  return createRouter({ routeTree, context: { queryClient } })
}

declare module '@tanstack/react-router' {
  interface Register {
    router: ReturnType<typeof makeRouter>
  }
}

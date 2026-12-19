import {
  createRootRouteWithContext,
  createRoute,
  createRouter,
  Outlet,
  type RouterHistory,
} from '@tanstack/react-router'
import type { QueryClient } from '@tanstack/react-query'
import { ListScreen } from './screens/ListScreen'
import { ReviewScreen } from './screens/ReviewScreen'
import { parseRangeSearch } from './range'

const rootRoute = createRootRouteWithContext<{ queryClient: QueryClient }>()({
  component: () => <Outlet />,
})

const listRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/',
  component: ListScreen,
})

export const reviewRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/$owner/$repo/$changeListNumber',
  params: {
    parse: (params) => ({ ...params, changeListNumber: Number(params.changeListNumber) }),
    stringify: (params) => ({ ...params, changeListNumber: String(params.changeListNumber) }),
  },
  validateSearch: parseRangeSearch,
  component: ReviewScreen,
})

const routeTree = rootRoute.addChildren([listRoute, reviewRoute])

export function makeRouter(queryClient: QueryClient, history?: RouterHistory) {
  return createRouter({ routeTree, context: { queryClient }, history })
}

declare module '@tanstack/react-router' {
  interface Register {
    router: ReturnType<typeof makeRouter>
  }
}

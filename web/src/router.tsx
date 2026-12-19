import {
  createRootRouteWithContext,
  createRoute,
  createRouter,
  Outlet,
} from '@tanstack/react-router'
import type { QueryClient } from '@tanstack/react-query'
import { ListScreen } from './screens/ListScreen'
import { ReviewScreen } from './screens/ReviewScreen'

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

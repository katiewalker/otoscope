import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider, createMemoryHistory } from '@tanstack/react-router'
import { render, screen, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { makeRouter } from '../router'

// The API client takes the global fetch when it is created, so this stands in before it is imported.
const fetchMock = vi.hoisted(() => {
  const mock = vi.fn<(input: Request) => Promise<Response>>()
  vi.stubGlobal('fetch', mock)
  return mock
})

const person = { username: 'sam-author', avatarUrl: '' }
const changeList = {
  summary: {
    changeList: { owner: 'acme', repo: 'widgets', changeListNumber: 7 },
    title: 'Retry uploads',
    author: person,
    reason: 'BACK_FOR_ANOTHER_ROUND',
    lastActivity: { kind: 'PUSHED', at: '2026-12-01T00:00:00Z' },
    additions: 1,
    deletions: 1,
    changedFiles: 1,
  },
  descriptionHtml: '<p>Hello</p>',
  commits: ['c1', 'c2', 'c3'].map((id) => ({ id })),
  lastReviewed: 'c1',
}

function openAt(address: string) {
  const queryClient = new QueryClient()
  const router = makeRouter(queryClient, createMemoryHistory({ initialEntries: [address] }))
  render(
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  return router
}

const requestedUrls = () =>
  fetchMock.mock.calls
    .map(([input]) => new URL(typeof input === 'string' ? input : input.url))
    .filter((url) => url.pathname.endsWith('/GetChangeList'))

beforeEach(() => {
  fetchMock.mockReset()
  fetchMock.mockImplementation((request) => {
    const body = new URL(request.url).pathname.endsWith('/GetViewer')
      ? { viewer: person }
      : changeList
    return Promise.resolve(Response.json(body))
  })
})

describe('the review screen address', () => {
  it('opens a range from the address', async () => {
    openAt('/acme/widgets/7?from=c1&to=c2')
    await screen.findByText('Hello')
    const [url] = requestedUrls() as [URL]
    expect(url.searchParams.get('view')).toBe('RANGE')
    expect(url.searchParams.get('from')).toBe('c1')
    expect(url.searchParams.get('to')).toBe('c2')
  })

  it('swaps since-last-review for the two commits it stands for', async () => {
    const router = openAt('/acme/widgets/7?view=since-last-review')

    await waitFor(() => {
      expect(router.state.location.search).toEqual({ from: 'c1', to: 'c3' })
    })
  })

  it('goes back and forward between ranges', async () => {
    const router = openAt('/acme/widgets/7?from=c1&to=c2')
    await screen.findByText('Hello')

    await router.navigate({ to: '.', search: { from: 'c2', to: 'c3' } })
    expect(router.state.location.search).toEqual({ from: 'c2', to: 'c3' })
    router.history.back()

    await waitFor(() => {
      expect(router.state.location.search).toEqual({ from: 'c1', to: 'c2' })
    })
    router.history.forward()
    await waitFor(() => {
      expect(router.state.location.search).toEqual({ from: 'c2', to: 'c3' })
    })
  })

  it('opens the whole PR when the address names no range', async () => {
    openAt('/acme/widgets/7')

    await screen.findByText('Hello')
    expect(requestedUrls()[0]?.searchParams.has('view')).toBe(false)
  })
})

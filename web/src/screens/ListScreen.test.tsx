import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider, createMemoryHistory } from '@tanstack/react-router'
import { render, screen } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { makeRouter } from '../router'

// The API client takes the global fetch when it is created, so this stands in before it is imported.
const fetchMock = vi.hoisted(() => {
  const mock = vi.fn<(input: Request) => Promise<Response>>()
  vi.stubGlobal('fetch', mock)
  return mock
})

const person = { username: 'sam-author', avatarUrl: '' }
const summary = (changeListNumber: number, reason: string) => ({
  changeList: { owner: 'acme', repo: 'widgets', changeListNumber },
  title: `CL ${changeListNumber}`,
  author: person,
  reason,
  lastActivity: { kind: 'PUSHED', at: '2026-12-01T00:00:00Z' },
  additions: 1,
  deletions: 1,
  changedFiles: 1,
})

beforeEach(() => {
  // jsdom has no EventSource, and this test doesn't use the live stream.
  vi.stubGlobal(
    'EventSource',
    class {
      addEventListener = vi.fn()
      close = vi.fn()
    },
  )
  fetchMock.mockImplementation((request) => {
    const body = new URL(request.url).pathname.endsWith('/GetViewer')
      ? { viewer: person }
      : {
          changeLists: [summary(1, 'BACK_FOR_ANOTHER_ROUND'), summary(2, 'NOT_REVIEWED_YET')],
          searchLimitReached: false,
        }
    return Promise.resolve(Response.json(body))
  })
})

describe('the CL list', () => {
  it('opens CLs that are back for another round on Since last review', async () => {
    const queryClient = new QueryClient()
    const router = makeRouter(queryClient, createMemoryHistory({ initialEntries: ['/'] }))
    render(
      <QueryClientProvider client={queryClient}>
        <RouterProvider router={router} />
      </QueryClientProvider>,
    )

    const back = await screen.findByRole('link', { name: /CL 1/ })
    const first = await screen.findByRole('link', { name: /CL 2/ })
    expect(back).toHaveAttribute('href', '/acme/widgets/1?view=since-last-review')
    expect(first).toHaveAttribute('href', '/acme/widgets/2')
  })
})

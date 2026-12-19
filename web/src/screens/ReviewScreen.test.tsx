import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider, createMemoryHistory } from '@tanstack/react-router'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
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
  base: 'c0',
  commits: [
    { id: 'c1', kind: 'COMMIT', madeAt: '2026-12-01T09:00:00Z' },
    { id: 'c2', kind: 'MERGE', madeAt: '2026-12-02T09:00:00Z' },
    { id: 'c3', kind: 'COMMIT', madeAt: '2026-12-03T09:00:00Z' },
  ],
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

describe('the review screen timeline', () => {
  it('Select a preset only while the shown range matches it', async () => {
    openAt('/acme/widgets/7?from=c1&to=c3')
    const sinceLastReview = await screen.findByRole('button', { name: 'Since last review' })

    expect(sinceLastReview).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByRole('button', { name: 'Whole PR' })).toHaveAttribute(
      'aria-pressed',
      'false',
    )
  })

  it('Select Whole PR when the address names no range', async () => {
    openAt('/acme/widgets/7')

    expect(await screen.findByRole('button', { name: 'Whole PR' })).toHaveAttribute(
      'aria-pressed',
      'true',
    )
  })

  it('Show the whole PR when the user picks Whole PR', async () => {
    const router = openAt('/acme/widgets/7?from=c1&to=c3')

    await userEvent.click(await screen.findByRole('button', { name: 'Whole PR' }))

    await waitFor(() => {
      expect(router.state.location.search).toEqual({})
    })
  })

  it('Show the commits after the last review when the user picks Since last review', async () => {
    const router = openAt('/acme/widgets/7')

    await userEvent.click(await screen.findByRole('button', { name: 'Since last review' }))

    await waitFor(() => {
      expect(router.state.location.search).toEqual({ from: 'c1', to: 'c3' })
    })
  })

  it('Turn off Since last review when the user has not reviewed the CL', async () => {
    fetchMock.mockImplementation((request) =>
      Promise.resolve(
        Response.json(
          new URL(request.url).pathname.endsWith('/GetViewer')
            ? { viewer: person }
            : { ...changeList, lastReviewed: null },
        ),
      ),
    )
    openAt('/acme/widgets/7')

    expect(await screen.findByRole('button', { name: 'Since last review' })).toBeDisabled()
  })

  it('Move the right handle to a commit halfway between the handles', async () => {
    const router = openAt('/acme/widgets/7?from=c1&to=c3')
    await screen.findByRole('list', { name: 'Commits' })

    await userEvent.click(screen.getAllByRole('button', { name: /Merge/ })[0] as HTMLElement)

    await waitFor(() => {
      expect(router.state.location.search).toEqual({ from: 'c1', to: 'c2' })
    })
  })

  it('Draw a circle for a merge, a square for a commit, and master for the base', async () => {
    openAt('/acme/widgets/7')
    const track = await screen.findByRole('list', { name: 'Commits' })

    const marks = Array.from(track.querySelectorAll('button'))

    expect(marks.map((mark) => mark.className)).toEqual([
      'mark commit',
      'mark commit',
      'mark merge',
      'mark commit',
    ])
    expect(marks[0]).toHaveAccessibleName('master')
  })
})

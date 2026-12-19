import { useEffect } from 'react'
import { useQueryClient, type InfiniteData, type QueryClient } from '@tanstack/react-query'
import type { components } from './api/schema'
import type { ChangeListRef, ChangeListSummary } from './api/client'
import { changeListsQuery } from './api/queries'

type ListPages = InfiniteData<components['schemas']['ListChangeListsResponse'], string | undefined>

/**
 * Keeps the cached CL list current from the WatchChanges stream while the list screen is mounted.
 * EventSource reconnects on its own; see api/WatchChanges.yaml for the messages.
 */
export function useLiveChangeLists() {
  const queryClient = useQueryClient()
  useEffect(() => {
    const source = new EventSource('/api/WatchChanges')
    let opened = false
    let sawMessage = false

    // Without a message ID the backend can't replay what was missed, so start over.
    source.addEventListener('open', () => {
      if (opened && !sawMessage) reloadList(queryClient)
      opened = true
    })
    source.addEventListener('ChangeListUpdated', (event: MessageEvent<string>) => {
      sawMessage = true
      const { summary } = JSON.parse(event.data) as components['schemas']['ChangeListUpdated']
      queryClient.setQueryData<ListPages>(
        changeListsQuery.queryKey,
        (pages) => pages && putOnTop(withoutChangeList(pages, summary.changeList), summary),
      )
    })
    source.addEventListener('ChangeListRemoved', (event: MessageEvent<string>) => {
      sawMessage = true
      const { changeList } = JSON.parse(event.data) as components['schemas']['ChangeListRemoved']
      queryClient.setQueryData<ListPages>(
        changeListsQuery.queryKey,
        (pages) => pages && withoutChangeList(pages, changeList),
      )
    })
    source.addEventListener('ReloadNeeded', () => {
      sawMessage = true
      reloadList(queryClient)
    })
    return () => {
      source.close()
    }
  }, [queryClient])
}

function reloadList(queryClient: QueryClient) {
  void queryClient.invalidateQueries({ queryKey: changeListsQuery.queryKey })
}

function withoutChangeList(pages: ListPages, changeList: ChangeListRef): ListPages {
  const isOther = (summary: ChangeListSummary) =>
    summary.changeList.owner !== changeList.owner ||
    summary.changeList.repo !== changeList.repo ||
    summary.changeList.changeListNumber !== changeList.changeListNumber
  return {
    ...pages,
    pages: pages.pages.map((page) => ({ ...page, changeLists: page.changeLists.filter(isOther) })),
  }
}

function putOnTop(pages: ListPages, summary: ChangeListSummary): ListPages {
  const [first, ...rest] = pages.pages
  return {
    ...pages,
    pages: [{ ...first, changeLists: [summary, ...first.changeLists] }, ...rest],
  }
}

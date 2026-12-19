import { useState } from 'react'
import type { ChangeListRef } from './api/client'

/**
 * Which of a CL's files are open, kept in the browser so they stay open across reloads. Files
 * start collapsed.
 */
export function useOpenFiles({ owner, repo, changeListNumber }: ChangeListRef) {
  const storageKey = `openFiles:${owner}/${repo}#${changeListNumber}`
  const [open, setOpen] = useState<Set<string>>(
    () => new Set(JSON.parse(localStorage.getItem(storageKey) ?? '[]') as string[]),
  )

  const update = (next: Set<string>) => {
    localStorage.setItem(storageKey, JSON.stringify([...next]))
    setOpen(next)
  }
  return {
    isOpen: (path: string) => open.has(path),
    toggle: (path: string) => {
      const next = new Set(open)
      if (!next.delete(path)) next.add(path)
      update(next)
    },
    expandAll: (paths: string[]) => {
      update(new Set(paths))
    },
    collapseAll: () => {
      update(new Set())
    },
  }
}

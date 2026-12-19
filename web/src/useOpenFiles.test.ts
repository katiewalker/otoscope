import { act, renderHook } from '@testing-library/react'
import { beforeEach, describe, expect, it } from 'vitest'
import type { ChangeListRef } from './api/client'
import { useOpenFiles } from './useOpenFiles'

const changeList: ChangeListRef = { owner: 'acme', repo: 'widgets', changeListNumber: 7 }

describe('useOpenFiles', () => {
  beforeEach(() => {
    localStorage.clear()
  })

  it('Start with every file closed when the user has never opened this CL', () => {
    const { result } = renderHook(() => useOpenFiles(changeList))

    expect(result.current.isOpen('src/a.ts')).toBe(false)
  })

  it('Open a closed file and close an open one when the user toggles it', () => {
    const { result } = renderHook(() => useOpenFiles(changeList))

    act(() => {
      result.current.toggle('src/a.ts')
    })
    const openAfterFirstToggle = result.current.isOpen('src/a.ts')
    act(() => {
      result.current.toggle('src/a.ts')
    })

    expect(openAfterFirstToggle).toBe(true)
    expect(result.current.isOpen('src/a.ts')).toBe(false)
  })

  it('Open exactly the given files when the user expands all', () => {
    const { result } = renderHook(() => useOpenFiles(changeList))

    act(() => {
      result.current.expandAll(['src/a.ts', 'src/b.ts'])
    })

    expect(result.current.isOpen('src/a.ts')).toBe(true)
    expect(result.current.isOpen('src/b.ts')).toBe(true)
    expect(result.current.isOpen('src/c.ts')).toBe(false)
  })

  it('Close every file when the user collapses all', () => {
    const { result } = renderHook(() => useOpenFiles(changeList))
    act(() => {
      result.current.expandAll(['src/a.ts', 'src/b.ts'])
    })

    act(() => {
      result.current.collapseAll()
    })

    expect(result.current.isOpen('src/a.ts')).toBe(false)
    expect(result.current.isOpen('src/b.ts')).toBe(false)
  })

  it('Reopen the files the user left open when the CL is opened again', () => {
    const first = renderHook(() => useOpenFiles(changeList))
    act(() => {
      first.result.current.toggle('src/a.ts')
    })
    first.unmount()

    const second = renderHook(() => useOpenFiles(changeList))

    expect(second.result.current.isOpen('src/a.ts')).toBe(true)
  })

  it('Keep each CL’s open files separate from other CLs in the same repo', () => {
    const first = renderHook(() => useOpenFiles(changeList))
    act(() => {
      first.result.current.toggle('src/a.ts')
    })

    const other = renderHook(() => useOpenFiles({ ...changeList, changeListNumber: 8 }))

    expect(other.result.current.isOpen('src/a.ts')).toBe(false)
  })
})

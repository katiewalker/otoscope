import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it } from 'vitest'
import type { ChangeListRef, FileDiff } from '../api/client'
import { FileList } from './FileList'

const changeList: ChangeListRef = { owner: 'acme', repo: 'widgets', changeListNumber: 7 }

describe('FileList', () => {
  beforeEach(() => {
    localStorage.clear()
  })

  it('Show every file collapsed, with the file count, when the user opens a CL', () => {
    const files = [modifiedFile('src/a.ts'), modifiedFile('src/b.ts')]

    render(<FileList changeList={changeList} files={files} />)

    expect(screen.getByText('2 files')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /src\/a\.ts/ })).toHaveAttribute(
      'aria-expanded',
      'false',
    )
    expect(screen.queryByText('const a = 1')).not.toBeInTheDocument()
  })

  it('Show the side-by-side lines of a file when the user clicks its header', async () => {
    const files = [modifiedFile('src/a.ts')]
    render(<FileList changeList={changeList} files={files} />)

    await userEvent.click(screen.getByRole('button', { name: /src\/a\.ts/ }))

    expect(screen.getByText('const a = 1')).toBeInTheDocument()
    expect(screen.getByText('const a = 2')).toBeInTheDocument()
  })

  it('Open and close every file when the user clicks Expand all and Collapse all', async () => {
    const files = [modifiedFile('src/a.ts'), modifiedFile('src/b.ts')]
    render(<FileList changeList={changeList} files={files} />)

    await userEvent.click(screen.getByRole('button', { name: 'Expand all' }))
    const openAfterExpand = screen
      .getAllByRole('button', { name: /src\// })
      .map((header) => header.getAttribute('aria-expanded'))
    await userEvent.click(screen.getByRole('button', { name: 'Collapse all' }))
    const openAfterCollapse = screen
      .getAllByRole('button', { name: /src\// })
      .map((header) => header.getAttribute('aria-expanded'))

    expect(openAfterExpand).toEqual(['true', 'true'])
    expect(openAfterCollapse).toEqual(['false', 'false'])
  })

  it('Keep a file open when the user comes back to the same CL', async () => {
    const files = [modifiedFile('src/a.ts')]
    const first = render(<FileList changeList={changeList} files={files} />)
    await userEvent.click(screen.getByRole('button', { name: /src\/a\.ts/ }))
    first.unmount()

    render(<FileList changeList={changeList} files={files} />)

    expect(screen.getByRole('button', { name: /src\/a\.ts/ })).toHaveAttribute(
      'aria-expanded',
      'true',
    )
  })

  it('Keep files collapsed in a different CL than the one the user opened them in', async () => {
    const files = [modifiedFile('src/a.ts')]
    const first = render(<FileList changeList={changeList} files={files} />)
    await userEvent.click(screen.getByRole('button', { name: /src\/a\.ts/ }))
    first.unmount()

    render(<FileList changeList={{ ...changeList, changeListNumber: 8 }} files={files} />)

    expect(screen.getByRole('button', { name: /src\/a\.ts/ })).toHaveAttribute(
      'aria-expanded',
      'false',
    )
  })

  it('Show both paths on a renamed file', () => {
    const files = [{ ...modifiedFile('src/new.ts'), status: 'RENAMED', oldPath: 'src/old.ts' }]

    render(<FileList changeList={changeList} files={files as FileDiff[]} />)

    expect(screen.getByText('src/old.ts → src/new.ts')).toBeInTheDocument()
  })

  it('Say a binary file is not shown instead of listing lines when it is opened', async () => {
    const files: FileDiff[] = [
      { ...modifiedFile('logo.png'), binary: true, additions: 0, deletions: 0, hunks: [] },
    ]
    render(<FileList changeList={changeList} files={files} />)

    await userEvent.click(screen.getByRole('button', { name: /logo\.png/ }))

    expect(screen.getByText('Binary file not shown.')).toBeInTheDocument()
  })

  it('Leave the old side empty on an added file and the new side empty on a deleted one', async () => {
    const added: FileDiff = {
      ...modifiedFile('new.ts'),
      status: 'ADDED',
      hunks: [{ rows: [{ changed: true, new: { number: 1, text: 'brand new line' } }] }],
    }
    const deleted: FileDiff = {
      ...modifiedFile('gone.ts'),
      status: 'DELETED',
      hunks: [{ rows: [{ changed: true, old: { number: 1, text: 'removed line' } }] }],
    }
    render(<FileList changeList={changeList} files={[added, deleted]} />)

    await userEvent.click(screen.getByRole('button', { name: 'Expand all' }))

    expect(screen.getByText('brand new line')).toHaveAttribute('data-side', 'new')
    expect(screen.getByText('removed line')).toHaveAttribute('data-side', 'old')
    expect(screen.getByText('Added')).toBeInTheDocument()
    expect(screen.getByText('Deleted')).toBeInTheDocument()
  })
})

function modifiedFile(path: string): FileDiff {
  return {
    path,
    status: 'MODIFIED',
    additions: 1,
    deletions: 1,
    lineCount: 10,
    binary: false,
    hunks: [
      {
        rows: [
          {
            changed: true,
            old: { number: 3, text: 'const a = 1' },
            new: { number: 3, text: 'const a = 2' },
          },
        ],
      },
    ],
  }
}

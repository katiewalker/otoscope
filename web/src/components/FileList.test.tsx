import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it } from 'vitest'
import type { ChangeListRef, FileDiff } from '../api/client'
import { sampleReview } from '../testdata/sampleReview'
import { FileList } from './FileList'

const changeList: ChangeListRef = { owner: 'acme', repo: 'widgets', changeListNumber: 7 }

describe('FileList', () => {
  beforeEach(() => {
    localStorage.clear()
  })

  it('Show every file of the sample review collapsed, with the file count', () => {
    render(<FileList changeList={changeList} files={sampleReview.files} threads={[]} />)

    expect(screen.getByText('4 files')).toBeInTheDocument()
    expect(fileHeaders().map((header) => header.getAttribute('aria-expanded'))).toEqual([
      'false',
      'false',
      'false',
      'false',
    ])
    expect(screen.queryByText('return send(file)')).not.toBeInTheDocument()
  })

  it('Show the old and new lines side by side when the user opens a modified file', async () => {
    render(<FileList changeList={changeList} files={sampleReview.files} threads={[]} />)

    await userEvent.click(screen.getByRole('button', { name: /src\/upload\.ts/ }))

    expect(screen.getByText('return send(file)')).toHaveAttribute('data-side', 'old')
    expect(screen.getByText('return retry(() => send(file))')).toHaveAttribute('data-side', 'new')
  })

  it('Open and close every file when the user clicks Expand all and Collapse all', async () => {
    render(<FileList changeList={changeList} files={sampleReview.files} threads={[]} />)

    await userEvent.click(screen.getByRole('button', { name: 'Expand all' }))
    const openAfterExpand = fileHeaders().map((header) => header.getAttribute('aria-expanded'))
    await userEvent.click(screen.getByRole('button', { name: 'Collapse all' }))
    const openAfterCollapse = fileHeaders().map((header) => header.getAttribute('aria-expanded'))

    expect(new Set(openAfterExpand)).toEqual(new Set(['true']))
    expect(new Set(openAfterCollapse)).toEqual(new Set(['false']))
  })

  it('Keep a file open when the user comes back to the same CL', async () => {
    const first = render(
      <FileList changeList={changeList} files={sampleReview.files} threads={[]} />,
    )
    await userEvent.click(screen.getByRole('button', { name: /src\/upload\.ts/ }))
    first.unmount()

    render(<FileList changeList={changeList} files={sampleReview.files} threads={[]} />)

    expect(screen.getByRole('button', { name: /src\/upload\.ts/ })).toHaveAttribute(
      'aria-expanded',
      'true',
    )
  })

  it('Keep files collapsed in a different CL than the one the user opened them in', async () => {
    const first = render(
      <FileList changeList={changeList} files={sampleReview.files} threads={[]} />,
    )
    await userEvent.click(screen.getByRole('button', { name: /src\/upload\.ts/ }))
    first.unmount()

    render(
      <FileList
        changeList={{ ...changeList, changeListNumber: 8 }}
        files={sampleReview.files}
        threads={[]}
      />,
    )

    expect(screen.getByRole('button', { name: /src\/upload\.ts/ })).toHaveAttribute(
      'aria-expanded',
      'false',
    )
  })

  it('Show both paths on a renamed file', () => {
    render(<FileList changeList={changeList} files={sampleReview.files} threads={[]} />)

    expect(screen.getByText('src/send.ts → src/net/send.ts')).toBeInTheDocument()
  })

  it('Say a renamed file with no edits has no lines changed when the user opens it', async () => {
    render(<FileList changeList={changeList} files={sampleReview.files} threads={[]} />)

    await userEvent.click(screen.getByRole('button', { name: /src\/net\/send\.ts/ }))

    expect(screen.getByText('No lines changed.')).toBeInTheDocument()
  })

  it('Say a binary file is not shown instead of listing lines when it is opened', async () => {
    render(<FileList changeList={changeList} files={sampleReview.files} threads={[]} />)

    await userEvent.click(screen.getByRole('button', { name: /retry-flow\.png/ }))

    expect(screen.getByText('Binary file not shown.')).toBeInTheDocument()
  })

  it('Leave the old side empty on an added file', async () => {
    render(<FileList changeList={changeList} files={sampleReview.files} threads={[]} />)

    await userEvent.click(screen.getByRole('button', { name: /src\/retry\.ts/ }))

    expect(screen.getByText('return attempt()')).toHaveAttribute('data-side', 'new')
    expect(
      within(screen.getByRole('region', { name: 'src/retry.ts' })).getByText('Added'),
    ).toBeInTheDocument()
  })

  it('Leave the new side empty on a deleted file', async () => {
    const deleted: FileDiff = {
      path: 'src/gone.ts',
      status: 'DELETED',
      additions: 0,
      deletions: 1,
      lineCount: 0,
      binary: false,
      hunks: [{ rows: [{ changed: true, old: { number: 1, text: 'removed line' } }] }],
    }
    render(<FileList changeList={changeList} files={[deleted]} threads={[]} />)

    await userEvent.click(screen.getByRole('button', { name: /src\/gone\.ts/ }))

    expect(screen.getByText('removed line')).toHaveAttribute('data-side', 'old')
    expect(screen.getByText('Deleted')).toBeInTheDocument()
  })
})

function fileHeaders() {
  return screen
    .getAllByRole('button')
    .filter((button) => button.getAttribute('aria-expanded') !== null)
}

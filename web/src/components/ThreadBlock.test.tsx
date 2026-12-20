import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import type { Thread } from '../api/client'
import { sampleReview } from '../testdata/sampleReview'
import { DiffRows } from './DiffRows'

const [activeThread, resolvedThread] = sampleReview.threads
const uploadHunks = sampleReview.files[0].hunks
const addedHunks = sampleReview.files[2].hunks
const draftThread: Thread = {
  ...activeThread,
  id: 'thread_old_draft',
  placement: { side: 'OLD', line: 10 },
  comments: [{ ...activeThread.comments[0], id: 'comment_draft', draft: true }],
}

describe('ThreadBlock', () => {
  it('Show an active thread open under its line on the new side', () => {
    render(<DiffRows hunks={uploadHunks} threads={[activeThread]} />)

    const thread = screen.getByRole('region', { name: 'Active thread' })
    expect(within(thread).getByText('Should this give up after the limit?')).toBeInTheDocument()
    expect(within(thread).getByText('Yes, retry will stop after three attempts.')).toBeVisible()
    expect(thread.closest('td')).toHaveClass('new')
    expect(thread.closest('tr')?.previousElementSibling).toHaveTextContent(
      'return retry(() => send(file))',
    )
  })

  it('Show a thread under its line on the old side', () => {
    render(<DiffRows hunks={uploadHunks} threads={[draftThread]} />)

    const thread = screen.getByRole('region', { name: 'Active thread' })
    expect(thread.closest('td')).toHaveClass('old')
    expect(thread.closest('tr')?.previousElementSibling).toHaveTextContent('return send(file)')
  })

  it('Fold a resolved thread to one line until the user clicks Show', async () => {
    render(<DiffRows hunks={addedHunks} threads={[resolvedThread]} />)

    expect(screen.getByText('Resolved · 1 comment')).toBeInTheDocument()
    expect(screen.queryByText('Please name this helper.')).not.toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: 'Show' }))
    expect(screen.getByText('Please name this helper.')).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: 'Hide' }))
    expect(screen.queryByText('Please name this helper.')).not.toBeInTheDocument()
  })

  it('Tag a draft comment', () => {
    render(<DiffRows hunks={uploadHunks} threads={[draftThread]} />)

    expect(screen.getByText('Draft')).toBeInTheDocument()
  })

  it('Not tag a comment that was sent', () => {
    render(<DiffRows hunks={uploadHunks} threads={[activeThread]} />)

    expect(screen.queryByText('Draft')).not.toBeInTheDocument()
  })

  it('Show the comment text as the HTML GitHub sent', () => {
    const html: Thread = {
      ...activeThread,
      comments: [{ ...activeThread.comments[0], bodyHtml: '<p>See <code>retry</code></p>' }],
    }
    render(<DiffRows hunks={uploadHunks} threads={[html]} />)

    expect(screen.getByText('retry', { selector: 'code' })).toBeInTheDocument()
  })

  it('Show a thread only under the line it is on', () => {
    const elsewhere: Thread = { ...activeThread, placement: { side: 'NEW', line: 999 } }
    const wrongSide: Thread = { ...activeThread, id: 'x', placement: { side: 'OLD', line: 42 } }
    render(<DiffRows hunks={uploadHunks} threads={[elsewhere, wrongSide]} />)

    expect(screen.queryByRole('region')).not.toBeInTheDocument()
  })
})

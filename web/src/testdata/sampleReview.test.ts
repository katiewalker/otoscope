import { describe, expect, it } from 'vitest'
import { sampleReview } from './sampleReview'

describe('sampleReview', () => {
  it('puts every thread on a file in the review', () => {
    const filePaths = sampleReview.files.map((file) => file.path)

    const threadPaths = sampleReview.threads.map((thread) => thread.path)

    for (const threadPath of threadPaths) expect(filePaths).toContain(threadPath)
  })

  it('has an active, a resolved and a draft thread', () => {
    const { threads } = sampleReview

    const active = threads.filter((thread) => !thread.resolved)
    const resolved = threads.filter((thread) => thread.resolved)
    const draft = threads.filter((thread) => thread.comments.some((comment) => comment.draft))

    expect(active.length).toBeGreaterThan(0)
    expect(resolved.length).toBeGreaterThan(0)
    expect(draft.length).toBeGreaterThan(0)
  })
})

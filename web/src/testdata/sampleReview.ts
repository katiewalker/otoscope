import type { components } from '../api/schema'

type Commit = components['schemas']['Commit']
type FileDiff = components['schemas']['FileDiff']
type Thread = components['schemas']['Thread']
type Person = components['schemas']['Person']

const samAuthor: Person = { username: 'sam-author', name: 'Sam Ortega', avatarUrl: '' }
const rinReviewer: Person = { username: 'rin-reviewer', name: null, avatarUrl: '' }

/**
 * A made-up CL for component tests: a modified file with a gap between two hunks, a renamed file, an
 * added file and a binary file, plus an active, a resolved and a draft thread.
 */
export const sampleReview = {
  commits: [
    commit('a1b2c3d', 'COMMIT', 'Retry failed uploads', samAuthor, '2026-12-01T09:00:00Z'),
    commit('b2c3d4e', 'MERGE', 'Merge main into retry-uploads', samAuthor, '2026-12-02T09:00:00Z'),
  ],
  files: [
    {
      path: 'src/upload.ts',
      status: 'MODIFIED',
      additions: 2,
      deletions: 1,
      lineCount: 60,
      binary: false,
      hunks: [
        {
          rows: [
            {
              changed: false,
              old: line(9, 'async function upload(file) {'),
              new: line(9, 'async function upload(file) {'),
            },
            {
              changed: true,
              old: line(10, '  return send(file)'),
              new: line(10, '  return retry(() => send(file))'),
            },
            { changed: false, old: line(11, '}'), new: line(11, '}') },
          ],
        },
        {
          rows: [
            {
              changed: false,
              old: line(40, 'export const limit = 3'),
              new: line(40, 'export const limit = 3'),
            },
            { changed: true, new: line(41, 'export const delayMs = 200') },
            { changed: false, old: line(41, ''), new: line(42, '') },
          ],
        },
      ],
    },
    {
      path: 'src/net/send.ts',
      oldPath: 'src/send.ts',
      status: 'RENAMED',
      additions: 0,
      deletions: 0,
      lineCount: 12,
      binary: false,
      hunks: [],
    },
    {
      path: 'src/retry.ts',
      status: 'ADDED',
      additions: 3,
      deletions: 0,
      lineCount: 3,
      binary: false,
      hunks: [
        {
          rows: [
            {
              changed: true,
              new: line(1, 'export function retry<T>(attempt: () => Promise<T>) {'),
            },
            { changed: true, new: line(2, '  return attempt()') },
            { changed: true, new: line(3, '}') },
          ],
        },
      ],
    },
    {
      path: 'docs/retry-flow.png',
      status: 'ADDED',
      additions: 0,
      deletions: 0,
      lineCount: 0,
      binary: true,
      hunks: [],
    },
  ],
  threads: [
    {
      id: 'thread_active',
      path: 'src/upload.ts',
      writtenOn: 'a1b2c3d',
      placement: { side: 'NEW', line: 10 },
      selectedText: 'retry(() => send(file))',
      resolved: false,
      canResolve: true,
      comments: [
        comment('comment_1', 'Should this give up after the limit?', rinReviewer, false),
        comment('comment_2', 'Yes, retry will stop after three attempts.', samAuthor, false),
      ],
    },
    {
      id: 'thread_resolved',
      path: 'src/retry.ts',
      writtenOn: 'a1b2c3d',
      placement: { side: 'NEW', line: 1 },
      resolved: true,
      canResolve: true,
      comments: [comment('comment_3', 'Please name this helper.', rinReviewer, false)],
    },
    {
      id: 'thread_draft',
      path: 'docs/retry-flow.png',
      writtenOn: 'b2c3d4e',
      placement: {},
      resolved: false,
      canResolve: true,
      comments: [comment('comment_4', 'Is this diagram current?', rinReviewer, true)],
    },
  ],
} satisfies { commits: Commit[]; files: FileDiff[]; threads: Thread[] }

function commit(
  id: string,
  kind: Commit['kind'],
  message: string,
  author: Person,
  madeAt: string,
): Commit {
  return { id, kind, message, author, madeAt }
}

function comment(
  id: string,
  text: string,
  author: Person,
  draft: boolean,
): Thread['comments'][number] {
  return { id, author, bodyHtml: `<p>${text}</p>`, createdAt: '2026-12-03T09:00:00Z', draft }
}

function line(number: number, text: string) {
  return { number, text }
}

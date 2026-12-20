import './ThreadBlock.css'
import { useState } from 'react'
import type { Thread } from '../api/client'
import { Comment } from './Comment'

/** A thread's comments. An active thread is open; a resolved one is folded to a line with Show. */
export function ThreadBlock({ thread }: { thread: Thread }) {
  const [shown, setShown] = useState(!thread.resolved)
  const status = thread.resolved ? 'resolved' : 'active'
  return (
    <section
      className={`thread-block ${status}`}
      aria-label={`${thread.resolved ? 'Resolved' : 'Active'} thread`}
    >
      {thread.resolved && (
        <div className="thread-fold">
          <span>
            Resolved · {thread.comments.length}{' '}
            {thread.comments.length === 1 ? 'comment' : 'comments'}
          </span>
          <button
            type="button"
            onClick={() => {
              setShown(!shown)
            }}
          >
            {shown ? 'Hide' : 'Show'}
          </button>
        </div>
      )}
      {shown && thread.comments.map((comment) => <Comment key={comment.id} comment={comment} />)}
    </section>
  )
}

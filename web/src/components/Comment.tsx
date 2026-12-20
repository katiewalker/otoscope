import './Comment.css'
import type { Comment as CommentData } from '../api/client'

/** One comment: its author, a draft tag if it hasn't been sent, and the text. */
export function Comment({ comment }: { comment: CommentData }) {
  return (
    <article className="comment">
      <header>
        {comment.author.avatarUrl && (
          <img className="avatar" src={comment.author.avatarUrl} alt="" width="20" height="20" />
        )}
        <span className="author">{comment.author.name ?? comment.author.username}</span>
        {comment.draft && <span className="draft-tag">Draft</span>}
      </header>
      {/* GitHub has already made this HTML safe, so it's shown as it is. */}
      <div className="comment-body" dangerouslySetInnerHTML={{ __html: comment.bodyHtml }} />
    </article>
  )
}

import './FileHeader.css'
import type { FileDiff } from '../api/client'

/** The file's name and line counts. Clicking it opens or closes the file. */
export function FileHeader({
  file,
  open,
  onToggle,
}: {
  file: FileDiff
  open: boolean
  onToggle: () => void
}) {
  return (
    <button type="button" className="file-header" aria-expanded={open} onClick={onToggle}>
      <svg
        className="chevron"
        width="12"
        height="12"
        viewBox="0 0 12 12"
        fill="none"
        stroke="currentColor"
        strokeWidth="1.75"
        aria-hidden="true"
      >
        <path d="M4 2l4 4-4 4" />
      </svg>
      <span className="file-path">
        {file.oldPath ? `${file.oldPath} → ${file.path}` : file.path}
      </span>
      {file.status !== 'MODIFIED' && file.status !== 'RENAMED' && (
        <span className="file-status">{file.status === 'ADDED' ? 'Added' : 'Deleted'}</span>
      )}
      {file.binary ? (
        <span className="file-counts">Binary</span>
      ) : (
        <span className="file-counts">
          <span className="added">+{file.additions}</span>
          <span className="removed">−{file.deletions}</span>
        </span>
      )}
    </button>
  )
}

import './FileDiff.css'
import type { FileDiff as FileDiffData, Thread } from '../api/client'
import { DiffRows } from './DiffRows'
import { FileHeader } from './FileHeader'

/** One changed file: its header, and its diff when open. */
export function FileDiff({
  file,
  threads,
  open,
  onToggle,
}: {
  file: FileDiffData
  threads: Thread[]
  open: boolean
  onToggle: () => void
}) {
  return (
    <section className="file-diff" aria-label={file.path}>
      <FileHeader file={file} open={open} onToggle={onToggle} />
      {open && <FileBody file={file} threads={threads} />}
    </section>
  )
}

function FileBody({ file, threads }: { file: FileDiffData; threads: Thread[] }) {
  if (file.binary) return <p className="file-message">Binary file not shown.</p>
  if (file.hunks.length === 0) return <p className="file-message">No lines changed.</p>
  return <DiffRows hunks={file.hunks} threads={threads} />
}

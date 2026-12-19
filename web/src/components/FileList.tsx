import './FileList.css'
import type { ChangeListRef, FileDiff as FileDiffData, Thread } from '../api/client'
import { useOpenFiles } from '../useOpenFiles'
import { FileDiff } from './FileDiff'

/** The file count with Expand all and Collapse all, above a diff for each file. */
export function FileList({
  changeList,
  files,
  threads,
}: {
  changeList: ChangeListRef
  files: FileDiffData[]
  threads: Thread[]
}) {
  const { isOpen, toggle, expandAll, collapseAll } = useOpenFiles(changeList)
  return (
    <section aria-label="Files">
      <div className="file-list-bar">
        <span>
          {files.length} {files.length === 1 ? 'file' : 'files'}
        </span>
        <button
          type="button"
          onClick={() => {
            expandAll(files.map((file) => file.path))
          }}
        >
          Expand all
        </button>
        <button type="button" onClick={collapseAll}>
          Collapse all
        </button>
      </div>
      {files.map((file) => (
        <FileDiff
          key={file.path}
          file={file}
          threads={threads.filter((thread) => thread.path === file.path)}
          open={isOpen(file.path)}
          onToggle={() => {
            toggle(file.path)
          }}
        />
      ))}
    </section>
  )
}

import type { ChangeListGroupModel } from '../viewModels'
import { ChangeListRow } from './ChangeListRow'

export function ChangeListGroup({ group }: { group: ChangeListGroupModel }) {
  return (
    <section className="cl-group" aria-label={group.title}>
      <h2>
        {group.title} · {group.changeLists.length}
      </h2>
      <div className="cl-rows">
        {group.changeLists.map((cl) => (
          <ChangeListRow
            key={`${cl.changeList.owner}/${cl.changeList.repo}#${cl.changeList.changeListNumber}`}
            cl={cl}
          />
        ))}
      </div>
    </section>
  )
}

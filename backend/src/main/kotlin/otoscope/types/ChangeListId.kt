package otoscope.types

import otoscope.api.model.ChangeListRef

/** One CL: pull request [number] in github.com/[owner]/[repo]. */
data class ChangeListId(val owner: String, val repo: String, val number: Int) {
    fun toRef() = ChangeListRef(owner = owner, repo = repo, changeListNumber = number)
}

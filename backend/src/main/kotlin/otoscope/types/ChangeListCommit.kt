package otoscope.types

import java.time.Instant
import otoscope.api.model.Commit
import otoscope.api.model.CommitKind

/** One commit on a CL's branch, as GitHub lists it. */
data class ChangeListCommit(
    val id: String,
    /** True for a commit with two parents, usually the base branch merged in. */
    val isMerge: Boolean,
    /** The first line of the commit message. */
    val headline: String,
    val author: GitHubUser,
    /** When the commit was made, not when it was pushed, which GitHub doesn't reliably record. */
    val madeAt: Instant,
) {
    fun toCommit() =
        Commit(
            id = id,
            kind = if (isMerge) CommitKind.MERGE else CommitKind.COMMIT,
            message = headline,
            author = author.toPerson(),
            madeAt = madeAt.toString(),
        )
}

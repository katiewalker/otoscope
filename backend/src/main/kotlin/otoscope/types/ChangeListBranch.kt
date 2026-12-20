package otoscope.types

/** A CL's branch as GitHub describes it, and how it relates to the user's reviews. */
data class ChangeListBranch(
    val baseBranchName: String,
    /** The newest commit on the base branch. */
    val baseBranchTip: String,
    val headCommit: String,
    /** Oldest first. */
    val commits: List<ChangeListCommit>,
    /** The commit of the user's latest submitted review, or null if the user hasn't reviewed. */
    val lastReviewedCommit: String?,
)

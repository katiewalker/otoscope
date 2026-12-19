package otoscope.threads

import otoscope.github.graphql.fragment.GitHubReviewCommentPage
import otoscope.github.graphql.fragment.GitHubReviewThread
import otoscope.github.graphql.type.DiffSide

/**
 * A review thread of a CL, with where GitHub says it is. Where otoscope shows it in a range is
 * worked out elsewhere.
 */
data class ReviewThread(
    val id: String,
    val path: String,
    /** The commit the thread's first comment was written on. */
    val writtenOn: String,
    /** The line GitHub shows it on now, or null if the line has since changed or gone. */
    val line: Int?,
    /** The line it was written on. */
    val originalLine: Int?,
    val side: Side,
    val outdated: Boolean,
    val resolved: Boolean,
    val canResolve: Boolean,
    /** Oldest first. */
    val comments: List<ReviewComment>,
) {
    enum class Side {
        OLD,
        NEW,
    }

    companion object {
        /** [comments] are all the thread's comments, which GitHub sends a page at a time. */
        fun fromGitHub(
            thread: GitHubReviewThread,
            comments: List<GitHubReviewCommentPage.Node>,
        ) =
            ReviewThread(
                id = thread.id,
                path = thread.path,
                writtenOn =
                    checkNotNull(comments.first().originalCommit) {
                            "GitHub didn't send the commit thread ${thread.id} was written on"
                        }
                        .oid,
                line = thread.line,
                originalLine = thread.originalLine,
                side =
                    when (thread.diffSide) {
                        DiffSide.LEFT -> Side.OLD
                        DiffSide.RIGHT -> Side.NEW
                        else -> error("Thread ${thread.id} has side ${thread.diffSide}")
                    },
                outdated = thread.isOutdated,
                resolved = thread.isResolved,
                canResolve = thread.viewerCanResolve,
                comments = comments.map { ReviewComment.fromGitHub(it) },
            )
    }
}

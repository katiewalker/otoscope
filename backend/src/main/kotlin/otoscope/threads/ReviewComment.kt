package otoscope.threads

import java.time.Instant
import otoscope.github.graphql.fragment.GitHubReviewCommentPage
import otoscope.github.graphql.type.PullRequestReviewCommentState
import otoscope.markers.ExtraCommentInfo
import otoscope.types.GitHubUser

/** One comment of a review thread, as GitHub has it. */
data class ReviewComment(
    val id: String,
    /** Null if the author's GitHub account has been deleted. */
    val author: GitHubUser?,
    val bodyHtml: String,
    val createdAt: Instant,
    /** True if it's in the user's pending review, which no one else can see. */
    val draft: Boolean,
    val extraInfo: ExtraCommentInfo,
) {
    companion object {
        fun fromGitHub(comment: GitHubReviewCommentPage.Node) =
            ReviewComment(
                id = comment.id,
                author =
                    comment.author?.let {
                        GitHubUser(
                            login = it.login,
                            name = it.onUser?.name,
                            avatarUrl = it.avatarUrl,
                        )
                    },
                bodyHtml = comment.bodyHTML,
                createdAt = Instant.parse(comment.createdAt),
                draft = comment.state == PullRequestReviewCommentState.PENDING,
                extraInfo = ExtraCommentInfo.readFrom(comment.body),
            )
    }
}

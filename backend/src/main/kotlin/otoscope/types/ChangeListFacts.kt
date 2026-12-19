package otoscope.types

import java.time.Instant
import otoscope.api.model.Activity
import otoscope.api.model.ActivityKind
import otoscope.api.model.ChangeListSummary
import otoscope.api.model.ReasonForShowing
import otoscope.github.graphql.fragment.GitHubPullRequest

/**
 * What otoscope knows about one CL from the user's side: whether it's waiting on them, and why.
 *
 * ```
 * val facts = ChangeListFacts.fromPullRequest(login, pullRequest, authorCommentedAt)
 * if (facts.isWaitingOnUser()) show(facts.toSummary())
 * ```
 */
data class ChangeListFacts(
    val id: ChangeListId,
    val title: String,
    val author: GitHubUser,
    val openedAt: Instant,
    /** When anything about the pull request last changed. */
    val updatedAt: Instant,
    val additions: Int,
    val deletions: Int,
    val changedFiles: Int,
    val userIsAuthor: Boolean,
    /** When the user last submitted a review, if they have. */
    val lastReviewedAt: Instant?,
    val latestCommitAt: Instant?,
    /** The user is asked to review the CL right now. */
    val reviewRequested: Boolean,
    /** When the author last submitted review comments, such as replies, after the user's review. */
    val authorCommentedAt: Instant?,
) {
    /** True if the CL is someone else's and isn't waiting on its author. */
    fun isWaitingOnUser(): Boolean =
        !userIsAuthor && reasonAndActivity().first != ReasonForShowing.WAITING_ON_AUTHOR

    /** True if the CL is someone else's and the user is asked to review it or has reviewed it. */
    fun userIsReviewer(): Boolean = !userIsAuthor && (reviewRequested || lastReviewedAt != null)

    /** The CL as the list and review screens show it. */
    fun toSummary(): ChangeListSummary {
        val (reason, activity) = reasonAndActivity()
        return ChangeListSummary(
            changeList = id.toRef(),
            title = title,
            author = author.toPerson(),
            reason = reason,
            lastActivity = activity,
            additions = additions,
            deletions = deletions,
            changedFiles = changedFiles,
        )
    }

    /**
     * Why the CL is or isn't on the user's list, and the author's latest activity.
     *
     * Not reviewed yet: no submitted review from the user.
     *
     * Back for another round: reviewed, and since then the author commented on the CL (such as
     * replying to a thread) or asked for the user's review again. Pushes alone don't count, since
     * the author may not be ready for another look.
     *
     * Otherwise it's waiting on the author.
     */
    private fun reasonAndActivity(): Pair<ReasonForShowing, Activity> {
        val latestAuthorAction =
            latestCommitAt
                ?.takeIf { it.isAfter(openedAt) }
                ?.let { Activity(ActivityKind.PUSHED, it.toString()) }
                ?: Activity(ActivityKind.OPENED, openedAt.toString())
        val reviewedAt =
            lastReviewedAt ?: return ReasonForShowing.NOT_REVIEWED_YET to latestAuthorAction
        val candidates = buildList {
            authorCommentedAt
                ?.takeIf { it.isAfter(reviewedAt) }
                ?.let { add(Activity(ActivityKind.REPLIED, it.toString())) }
            // GitHub drops a request once the user reviews, so a request now was made since then.
            // GitHub keeps no time for a request, so use the pull request's last change.
            if (reviewRequested) add(Activity(ActivityKind.REVIEW_REQUESTED, updatedAt.toString()))
        }
        if (candidates.isEmpty()) return ReasonForShowing.WAITING_ON_AUTHOR to latestAuthorAction
        return ReasonForShowing.BACK_FOR_ANOTHER_ROUND to candidates.maxBy { Instant.parse(it.at) }
    }

    companion object {
        /** The facts about [pullRequest] for the user [login]. */
        fun fromPullRequest(
            login: String,
            pullRequest: GitHubPullRequest,
            authorCommentedAt: Instant?,
        ): ChangeListFacts {
            val author =
                pullRequest.author?.let {
                    GitHubUser(login = it.login, name = it.onUser?.name, avatarUrl = it.avatarUrl)
                } ?: GHOST
            val latestCommit = pullRequest.commits.nodes?.filterNotNull()?.lastOrNull()?.commit
            return ChangeListFacts(
                id =
                    ChangeListId(
                        owner = pullRequest.repository.owner.login,
                        repo = pullRequest.repository.name,
                        number = pullRequest.number,
                    ),
                title = pullRequest.title,
                author = author,
                openedAt = Instant.parse(pullRequest.createdAt),
                updatedAt = Instant.parse(pullRequest.updatedAt),
                additions = pullRequest.additions,
                deletions = pullRequest.deletions,
                changedFiles = pullRequest.changedFiles,
                userIsAuthor = author.login.equals(login, ignoreCase = true),
                lastReviewedAt =
                    pullRequest.userReviews?.nodes?.lastOrNull()?.submittedAt?.let {
                        Instant.parse(it)
                    },
                latestCommitAt = latestCommit?.let { Instant.parse(it.committedDate) },
                reviewRequested = pullRequest.viewerLatestReviewRequest != null,
                authorCommentedAt = authorCommentedAt,
            )
        }

        // GitHub shows deleted accounts as "ghost".
        private val GHOST =
            GitHubUser(
                login = "ghost",
                name = null,
                avatarUrl = "https://avatars.githubusercontent.com/u/10137?v=4",
            )
    }
}

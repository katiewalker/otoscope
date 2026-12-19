package otoscope.types

import java.time.Instant
import otoscope.api.model.Activity
import otoscope.api.model.ActivityKind
import otoscope.api.model.ChangeListRef
import otoscope.api.model.ChangeListSummary
import otoscope.api.model.Person
import otoscope.api.model.ReasonForShowing
import otoscope.github.graphql.fragment.GitHubLatestReview
import otoscope.github.graphql.fragment.GitHubPullRequest

/**
 * What otoscope knows about one CL from the user's side: whether it's waiting on them, and why.
 *
 * ```
 * val facts = ChangeListFacts.fromPullRequest(login, pullRequest, reviewRequested, latestReviews)
 * if (facts.isWaitingOnUser()) show(facts.toSummary())
 * ```
 */
data class ChangeListFacts(
    val ref: ChangeListRef,
    val title: String,
    val author: Person,
    val openedAt: Instant,
    /** When anything about the pull request last changed. */
    val updatedAt: Instant,
    val additions: Int,
    val deletions: Int,
    val changedFiles: Int,
    val userIsAuthor: Boolean,
    /** The user's latest submitted review, if any. */
    val lastReview: Review?,
    val latestCommit: CommitPoint?,
    /** The user is asked to review the CL right now. */
    val reviewRequested: Boolean,
    /** When the author last submitted review comments, such as replies to threads. */
    val authorCommentedAt: Instant?,
) {
    data class Review(val submittedAt: Instant, val commit: String?)

    data class CommitPoint(val id: String, val madeAt: Instant)

    /** True if the CL is someone else's and isn't waiting on its author. */
    fun isWaitingOnUser(): Boolean = !userIsAuthor && reasonAndActivity() != null

    /** The CL as the list screen shows it. Throws if it isn't waiting on the user. */
    fun toSummary(): ChangeListSummary {
        val (reason, activity) =
            checkNotNull(reasonAndActivity()) { "${ref} is waiting on its author" }
        return ChangeListSummary(
            changeList = ref,
            title = title,
            author = author,
            reason = reason,
            lastActivity = activity,
            additions = additions,
            deletions = deletions,
            changedFiles = changedFiles,
        )
    }

    /**
     * Why the CL is on the user's list, and the author's latest activity, or null if it's waiting
     * on the author.
     *
     * Not reviewed yet: no submitted review from the user.
     *
     * Back for another round: reviewed, and since then the author pushed (the head commit differs
     * from the reviewed one), commented on the CL (such as replying to a thread), or asked for the
     * user's review again.
     */
    private fun reasonAndActivity(): Pair<ReasonForShowing, Activity>? {
        val review = lastReview
        if (review == null) {
            val pushedAt = latestCommit?.madeAt?.takeIf { it.isAfter(openedAt) }
            val latest =
                pushedAt?.let { Activity(ActivityKind.PUSHED, it.toString()) }
                    ?: Activity(ActivityKind.OPENED, openedAt.toString())
            return ReasonForShowing.NOT_REVIEWED_YET to latest
        }
        val since = review.submittedAt
        val pushed = latestCommit != null && latestCommit.id != review.commit
        val candidates = buildList {
            if (pushed)
                add(
                    Activity(
                        ActivityKind.PUSHED,
                        maxOf(latestCommit.madeAt, openedAt).toString(),
                    ),
                )
            authorCommentedAt
                ?.takeIf { it.isAfter(since) }
                ?.let { add(Activity(ActivityKind.REPLIED, it.toString())) }
            // GitHub drops a request once the user reviews, so a request now was made since then.
            // GitHub keeps no time for a request, so use the pull request's last change.
            if (reviewRequested && !pushed)
                add(Activity(ActivityKind.REVIEW_REQUESTED, updatedAt.toString()))
        }
        if (candidates.isEmpty()) return null
        return ReasonForShowing.BACK_FOR_ANOTHER_ROUND to candidates.maxBy { Instant.parse(it.at) }
    }

    companion object {
        /**
         * The facts about [pullRequest] for the user [login], who [reviewRequested] says is
         * currently asked to review it. [latestReviews] is passed in whole, because GitHub sends at
         * most 100 with the pull request; GitHubApi fetches the rest.
         */
        fun fromPullRequest(
            login: String,
            pullRequest: GitHubPullRequest,
            reviewRequested: Boolean,
            latestReviews: List<GitHubLatestReview>,
        ): ChangeListFacts {
            val author =
                pullRequest.author?.let {
                    Person(username = it.login, name = it.onUser?.name, avatarUrl = it.avatarUrl)
                } ?: GHOST
            val myLatestReview =
                pullRequest.myReviews?.nodes?.filterNotNull()?.lastOrNull()?.let { review ->
                    review.submittedAt?.let { Review(Instant.parse(it), review.commit?.oid) }
                }
            val latestCommit = pullRequest.commits.nodes?.filterNotNull()?.lastOrNull()?.commit
            return ChangeListFacts(
                ref =
                    ChangeListRef(
                        owner = pullRequest.repository.owner.login,
                        repo = pullRequest.repository.name,
                        changeListNumber = pullRequest.number,
                    ),
                title = pullRequest.title,
                author = author,
                openedAt = Instant.parse(pullRequest.createdAt),
                updatedAt = Instant.parse(pullRequest.updatedAt),
                additions = pullRequest.additions,
                deletions = pullRequest.deletions,
                changedFiles = pullRequest.changedFiles,
                userIsAuthor = author.username.equals(login, ignoreCase = true),
                lastReview = myLatestReview,
                latestCommit =
                    latestCommit?.let { CommitPoint(it.oid, Instant.parse(it.committedDate)) },
                reviewRequested = reviewRequested,
                authorCommentedAt =
                    latestReviews
                        .firstOrNull { it.author?.login.equals(author.username, ignoreCase = true) }
                        ?.submittedAt
                        ?.let { Instant.parse(it) },
            )
        }

        // GitHub shows deleted accounts as "ghost".
        private val GHOST =
            Person(
                username = "ghost",
                name = null,
                avatarUrl = "https://avatars.githubusercontent.com/u/10137?v=4",
            )
    }
}

package otoscope

import java.time.Instant
import otoscope.api.model.Activity
import otoscope.api.model.ActivityKind
import otoscope.api.model.ChangeListRef
import otoscope.api.model.ChangeListSummary
import otoscope.api.model.Person
import otoscope.api.model.ReasonForShowing
import otoscope.github.graphql.fragment.GitHubPullRequestFields
import otoscope.github.graphql.fragment.GitHubReviewCommentFields
import otoscope.github.graphql.fragment.GitHubReviewRequestFields
import otoscope.github.graphql.fragment.GitHubReviewRequestedEventFields

/**
 * What otoscope knows about one CL from the user's side: whether it's waiting on them, and why.
 *
 * ```
 * val facts = ChangeListFacts.fromPullRequestFields(login, pr, reviewRequests, reviewRequestedEvents, threads)
 * if (facts.isWaitingOnUser()) show(facts.toSummary())
 * ```
 */
class ChangeListFacts(
    val ref: ChangeListRef,
    val title: String,
    val author: Person,
    val openedAt: Instant,
    val additions: Int,
    val deletions: Int,
    val changedFiles: Int,
    val userIsAuthor: Boolean,
    /** The user's latest submitted review, if any. */
    val lastReview: Review?,
    val latestCommit: CommitPoint?,
    /** The user's review is requested right now. */
    val reviewRequested: Boolean,
    /** When the user's review was requested. */
    val reviewRequestedAt: List<Instant>,
    /** Times of the author's comments on threads the user started. */
    val authorRepliesAt: List<Instant>,
) {
    data class Review(val submittedAt: Instant, val commit: String?)

    data class CommitPoint(val id: String, val madeAt: Instant)

    /** A review thread: who started it, and all its comments. */
    data class Thread(val startedBy: String?, val comments: List<GitHubReviewCommentFields>)

    /** True if the CL is someone else's and isn't waiting on its author. */
    fun isWaitingOnUser(): Boolean = !userIsAuthor && reasonAndActivity() != null

    /** The CL as the list screen shows it. Throws if it isn't waiting on the user. */
    fun toSummary(): ChangeListSummary {
        val (reason, activity) =
            checkNotNull(reasonAndActivity()) { "$ref is waiting on its author" }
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
     * from the reviewed one), replied on one of the user's threads, or asked for the user's review
     * again.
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
                    Activity(ActivityKind.PUSHED, maxOf(latestCommit!!.madeAt, openedAt).toString())
                )
            authorRepliesAt
                .filter { it.isAfter(since) }
                .maxOrNull()
                ?.let { add(Activity(ActivityKind.REPLIED, it.toString())) }
            if (reviewRequested && !pushed) {
                reviewRequestedAt
                    .filter { it.isAfter(since) }
                    .maxOrNull()
                    ?.let { add(Activity(ActivityKind.REVIEW_REQUESTED, it.toString())) }
            }
        }
        if (candidates.isEmpty()) return null
        return ReasonForShowing.BACK_FOR_ANOTHER_ROUND to candidates.maxBy { Instant.parse(it.at) }
    }

    companion object {
        /**
         * The facts about pull request [pr] for the user [login]. The lists are passed in whole,
         * because GitHub sends at most 100 items of each with the pull request; GitHubApi fetches
         * the rest.
         */
        fun fromPullRequestFields(
            login: String,
            pr: GitHubPullRequestFields,
            reviewRequests: List<GitHubReviewRequestFields>,
            reviewRequestedEvents: List<GitHubReviewRequestedEventFields>,
            threads: List<Thread>,
        ): ChangeListFacts {
            val author =
                pr.author?.let {
                    Person(username = it.login, name = it.onUser?.name, avatarUrl = it.avatarUrl)
                } ?: GHOST
            val review =
                pr.myReviews?.nodes?.filterNotNull()?.lastOrNull()?.let { r ->
                    r.submittedAt?.let { Review(Instant.parse(it), r.commit?.oid) }
                }
            val commit = pr.commits.nodes?.filterNotNull()?.lastOrNull()?.commit
            return ChangeListFacts(
                ref =
                    ChangeListRef(
                        owner = pr.repository.owner.login,
                        repo = pr.repository.name,
                        changeListNumber = pr.number,
                    ),
                title = pr.title,
                author = author,
                openedAt = Instant.parse(pr.createdAt),
                additions = pr.additions,
                deletions = pr.deletions,
                changedFiles = pr.changedFiles,
                userIsAuthor = author.username.equals(login, ignoreCase = true),
                lastReview = review,
                latestCommit = commit?.let { CommitPoint(it.oid, Instant.parse(it.committedDate)) },
                reviewRequested =
                    reviewRequests.any {
                        it.requestedReviewer?.onUser?.login.equals(login, ignoreCase = true)
                    },
                reviewRequestedAt =
                    reviewRequestedEvents
                        .filter {
                            it.requestedReviewer?.onUser?.login.equals(login, ignoreCase = true)
                        }
                        .map { Instant.parse(it.createdAt) },
                authorRepliesAt =
                    threads
                        .filter { it.startedBy.equals(login, ignoreCase = true) }
                        .flatMap { it.comments }
                        .filter { it.author?.login.equals(author.username, ignoreCase = true) }
                        .map { Instant.parse(it.createdAt) },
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

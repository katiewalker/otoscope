package otoscope.types

import java.time.Instant
import otoscope.api.model.Activity
import otoscope.api.model.ActivityKind
import otoscope.api.model.ChangeListRef
import otoscope.api.model.ChangeListSummary
import otoscope.api.model.Person
import otoscope.api.model.ReasonForShowing
import otoscope.github.graphql.fragment.GitHubPullRequestFields
import otoscope.github.graphql.fragment.GitHubReviewCommentFields
import otoscope.github.graphql.fragment.GitHubReviewRequestedEventFields

/**
 * What otoscope knows about one CL from the user's side: whether it's waiting on them, and why.
 *
 * ```
 * val facts = ChangeListFacts.fromPullRequestFields(login, pr, reviewRequested, reviewRequestedEvents, threads)
 * if (facts.isWaitingOnUser()) show(facts.toSummary())
 * ```
 */
class ChangeListFacts(
    val about: About,
    val userIsAuthor: Boolean,
    /** The user's latest submitted review, if any. */
    val lastReview: Review?,
    val latestCommit: CommitPoint?,
    val reviewRequests: ReviewRequests,
    /** Times of the author's comments on threads the user started. */
    val authorRepliesAt: List<Instant>,
) {
    /** What the CL is, whoever looks at it. */
    data class About(
        val ref: ChangeListRef,
        val title: String,
        val author: Person,
        val openedAt: Instant,
        val additions: Int,
        val deletions: Int,
        val changedFiles: Int,
    )

    /** Whether the user's review is requested right now, and when it was asked for. */
    data class ReviewRequests(val pending: Boolean, val madeAt: List<Instant>)

    data class Review(val submittedAt: Instant, val commit: String?)

    data class CommitPoint(val id: String, val madeAt: Instant)

    /** A review thread: who started it, and all its comments. */
    data class Thread(val startedBy: String?, val comments: List<GitHubReviewCommentFields>)

    /** True if the CL is someone else's and isn't waiting on its author. */
    fun isWaitingOnUser(): Boolean = !userIsAuthor && reasonAndActivity() != null

    /** The CL as the list screen shows it. Throws if it isn't waiting on the user. */
    fun toSummary(): ChangeListSummary {
        val (reason, activity) =
            checkNotNull(reasonAndActivity()) { "${about.ref} is waiting on its author" }
        return ChangeListSummary(
            changeList = about.ref,
            title = about.title,
            author = about.author,
            reason = reason,
            lastActivity = activity,
            additions = about.additions,
            deletions = about.deletions,
            changedFiles = about.changedFiles,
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
            val pushedAt = latestCommit?.madeAt?.takeIf { it.isAfter(about.openedAt) }
            val latest =
                pushedAt?.let { Activity(ActivityKind.PUSHED, it.toString()) }
                    ?: Activity(ActivityKind.OPENED, about.openedAt.toString())
            return ReasonForShowing.NOT_REVIEWED_YET to latest
        }
        val since = review.submittedAt
        val pushed = latestCommit != null && latestCommit.id != review.commit
        val candidates = buildList {
            if (pushed)
                add(
                    Activity(
                        ActivityKind.PUSHED,
                        maxOf(latestCommit.madeAt, about.openedAt).toString(),
                    ),
                )
            authorRepliesAt
                .filter { it.isAfter(since) }
                .maxOrNull()
                ?.let { add(Activity(ActivityKind.REPLIED, it.toString())) }
            if (reviewRequests.pending && !pushed) {
                reviewRequests.madeAt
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
         * The facts about pull request [pr] for the user [login], who [reviewRequested] says is
         * currently asked to review it. The lists are passed in whole, because GitHub sends at most
         * 100 items of each with the pull request; GitHubApi fetches the rest.
         */
        fun fromPullRequestFields(
            login: String,
            pr: GitHubPullRequestFields,
            reviewRequested: Boolean,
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
                about =
                    About(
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
                    ),
                userIsAuthor = author.username.equals(login, ignoreCase = true),
                lastReview = review,
                latestCommit = commit?.let { CommitPoint(it.oid, Instant.parse(it.committedDate)) },
                reviewRequests =
                    ReviewRequests(
                        pending = reviewRequested,
                        madeAt =
                            reviewRequestedEvents
                                .filter {
                                    it.requestedReviewer
                                        ?.onUser
                                        ?.login
                                        .equals(login, ignoreCase = true)
                                }
                                .map { Instant.parse(it.createdAt) },
                    ),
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

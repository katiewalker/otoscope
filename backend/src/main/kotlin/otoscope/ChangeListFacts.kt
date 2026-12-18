package otoscope

import java.time.Instant
import otoscope.api.model.Activity
import otoscope.api.model.ActivityKind
import otoscope.api.model.ChangeListSummary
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
@Suppress("LongParameterList")
class ChangeListFacts(
    val id: ChangeListId,
    val title: String,
    val author: GitHubUser,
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
    fun isWaitingOnUser(): Boolean =
        !userIsAuthor && reasonAndActivity().first != ReasonForShowing.WAITING_ON_AUTHOR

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
     * Back for another round: reviewed, and since then the author pushed (the head commit differs
     * from the reviewed one), replied on one of the user's threads, or asked for the user's review
     * again.
     *
     * Otherwise it's waiting on the author.
     */
    private fun reasonAndActivity(): Pair<ReasonForShowing, Activity> {
        val pushedAt = latestCommit?.madeAt?.takeIf { it.isAfter(openedAt) }
        val latestAuthorAction =
            pushedAt?.let { Activity(ActivityKind.PUSHED, it.toString()) }
                ?: Activity(ActivityKind.OPENED, openedAt.toString())
        val review = lastReview ?: return ReasonForShowing.NOT_REVIEWED_YET to latestAuthorAction
        val backAt = authorActivitySince(review)
        return if (backAt == null) ReasonForShowing.WAITING_ON_AUTHOR to latestAuthorAction
        else ReasonForShowing.BACK_FOR_ANOTHER_ROUND to backAt
    }

    /** The author's latest push, reply or review request since [review], if any. */
    private fun authorActivitySince(review: Review): Activity? {
        val since = review.submittedAt
        val pushedCommit = latestCommit?.takeIf { it.id != review.commit }
        val candidates = buildList {
            pushedCommit?.let {
                add(Activity(ActivityKind.PUSHED, maxOf(it.madeAt, openedAt).toString()))
            }
            authorRepliesAt
                .filter { it.isAfter(since) }
                .maxOrNull()
                ?.let { add(Activity(ActivityKind.REPLIED, it.toString())) }
            if (reviewRequested && pushedCommit == null) {
                reviewRequestedAt
                    .filter { it.isAfter(since) }
                    .maxOrNull()
                    ?.let { add(Activity(ActivityKind.REVIEW_REQUESTED, it.toString())) }
            }
        }
        return candidates.maxByOrNull { Instant.parse(it.at) }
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
                    GitHubUser(login = it.login, name = it.onUser?.name, avatarUrl = it.avatarUrl)
                } ?: GHOST
            val review =
                pr.myReviews?.nodes?.filterNotNull()?.lastOrNull()?.let { r ->
                    r.submittedAt?.let { Review(Instant.parse(it), r.commit?.oid) }
                }
            val commit = pr.commits.nodes?.filterNotNull()?.lastOrNull()?.commit
            return ChangeListFacts(
                id =
                    ChangeListId(
                        owner = pr.repository.owner.login,
                        repo = pr.repository.name,
                        number = pr.number,
                    ),
                title = pr.title,
                author = author,
                openedAt = Instant.parse(pr.createdAt),
                additions = pr.additions,
                deletions = pr.deletions,
                changedFiles = pr.changedFiles,
                userIsAuthor = author.login.equals(login, ignoreCase = true),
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
                        .filter { it.author?.login.equals(author.login, ignoreCase = true) }
                        .map { Instant.parse(it.createdAt) },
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

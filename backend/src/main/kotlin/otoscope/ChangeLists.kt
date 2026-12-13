package otoscope

import otoscope.api.model.Activity
import otoscope.api.model.ActivityKind
import otoscope.api.model.ChangeListRef
import otoscope.api.model.ChangeListSummary
import otoscope.api.model.Person
import otoscope.api.model.ReasonForShowing
import otoscope.github.graphql.fragment.ChangeListFields
import otoscope.github.graphql.fragment.RequestEventFields
import otoscope.github.graphql.fragment.ReviewRequestFields
import otoscope.github.graphql.fragment.ThreadCommentFields
import java.time.Instant

data class ChangeListFacts(
    val ref: ChangeListRef,
    val title: String,
    val author: Person,
    val openedAt: Instant,
    val additions: Int,
    val deletions: Int,
    val changedFiles: Int,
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
    data class Thread(val startedBy: String?, val comments: List<ThreadCommentFields>)
}

/**
 * Works out why the CL is on the user's list (its ReasonForShowing) and the author's latest activity.
 *
 * Not reviewed yet: no submitted review from the user.
 * Back for another round: reviewed, and since then the author pushed (the head commit
 * differs from the reviewed one), replied on one of the user's threads, or asked for
 * the user's review again. Otherwise it's waiting on the author.
 *
 * ```
 * summarize(pr.toFacts(login)).reason
 * ```
 */
fun summarize(f: ChangeListFacts): ChangeListSummary {
    val opened = Activity(ActivityKind.OPENED, f.openedAt.toString())
    val pushedAt = f.latestCommit?.madeAt?.takeIf { it.isAfter(f.openedAt) }
    val latestAuthorAction = pushedAt?.let { Activity(ActivityKind.PUSHED, it.toString()) } ?: opened

    val review = f.lastReview
    val (reason, activity) = if (review == null) {
        ReasonForShowing.NOT_REVIEWED_YET to latestAuthorAction
    } else {
        val since = review.submittedAt
        val candidates = buildList {
            val pushed = f.latestCommit != null && f.latestCommit.id != review.commit
            if (pushed) add(Activity(ActivityKind.PUSHED, maxOf(f.latestCommit!!.madeAt, f.openedAt).toString()))
            f.authorRepliesAt.filter { it.isAfter(since) }.maxOrNull()
                ?.let { add(Activity(ActivityKind.REPLIED, it.toString())) }
            if (f.reviewRequested && !pushed) {
                val at = f.reviewRequestedAt.filter { it.isAfter(since) }.maxOrNull()
                if (at != null) add(Activity(ActivityKind.REVIEW_REQUESTED, at.toString()))
            }
        }
        if (candidates.isEmpty()) ReasonForShowing.WAITING_ON_AUTHOR to latestAuthorAction
        else ReasonForShowing.BACK_FOR_ANOTHER_ROUND to candidates.maxBy { Instant.parse(it.at) }
    }
    return ChangeListSummary(
        changeList = f.ref,
        title = f.title,
        author = f.author,
        reason = reason,
        lastActivity = activity,
        additions = f.additions,
        deletions = f.deletions,
        changedFiles = f.changedFiles,
    )
}

/** The list screen's CLs: everything waiting on the user, most recent activity first. */
fun waitingOnUser(all: List<ChangeListFacts>, login: String): List<ChangeListSummary> =
    all.asSequence()
        .filter { !it.author.username.equals(login, ignoreCase = true) }
        .map(::summarize)
        .filter { it.reason != ReasonForShowing.WAITING_ON_AUTHOR }
        .distinctBy { it.changeList }
        .sortedByDescending { Instant.parse(it.lastActivity.at) }
        .toList()

private val ghost = Person(username = "ghost", name = null, avatarUrl = "https://avatars.githubusercontent.com/u/10137?v=4")

/**
 * The facts about this CL for [login]. The lists are passed in whole, because GitHub sends at most
 * 100 items of each with the CL; GitHubApi fetches the rest.
 */
fun ChangeListFields.toFacts(
    login: String,
    reviewRequests: List<ReviewRequestFields>,
    requestEvents: List<RequestEventFields>,
    threads: List<ChangeListFacts.Thread>,
): ChangeListFacts {
    val author = author?.let { Person(username = it.login, name = it.onUser?.name, avatarUrl = it.avatarUrl) } ?: ghost
    val review = myReviews?.nodes?.filterNotNull()?.lastOrNull()?.let { r ->
        r.submittedAt?.let { ChangeListFacts.Review(Instant.parse(it), r.commit?.oid) }
    }
    val commit = commits.nodes?.filterNotNull()?.lastOrNull()?.commit
    val requested = reviewRequests.any { it.requestedReviewer?.onUser?.login.equals(login, ignoreCase = true) }
    val requestedAt = requestEvents
        .filter { it.requestedReviewer?.onUser?.login.equals(login, ignoreCase = true) }
        .map { Instant.parse(it.createdAt) }
    val authorLogin = author.username
    val replies = threads
        .filter { it.startedBy.equals(login, ignoreCase = true) }
        .flatMap { it.comments }
        .filter { it.author?.login.equals(authorLogin, ignoreCase = true) }
        .map { Instant.parse(it.createdAt) }
    return ChangeListFacts(
        ref = ChangeListRef(owner = repository.owner.login, repo = repository.name, changeListNumber = number),
        title = title,
        author = author,
        openedAt = Instant.parse(createdAt),
        additions = additions,
        deletions = deletions,
        changedFiles = changedFiles,
        lastReview = review,
        latestCommit = commit?.let { ChangeListFacts.CommitPoint(it.oid, Instant.parse(it.committedDate)) },
        reviewRequested = requested,
        reviewRequestedAt = requestedAt,
        authorRepliesAt = replies,
    )
}

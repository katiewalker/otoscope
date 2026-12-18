package otoscope

import otoscope.api.model.Person

/** GitHub GraphQL answers for tests, built from the values a test cares about. */
object GitHubJson {
    /** A search page of pull requests, of [found] in all. */
    fun searchPage(found: Int, hasNextPage: Boolean, endCursor: String?, vararg nodes: String) =
        """{"data":{"search":{"issueCount":$found,"pageInfo":{"hasNextPage":$hasNextPage,"endCursor":${endCursor?.let { "\"$it\"" }}},"nodes":[${nodes.joinToString()}]}}}"""

    /**
     * A pull request in acme/widgets with one commit ("first-commit") from before it was opened. By
     * default the user hasn't reviewed it, and it has no review requests or threads.
     */
    fun pullRequest(
        number: Int,
        title: String,
        author: Person,
        openedAt: String,
        additions: Int = 1,
        deletions: Int = 1,
        changedFiles: Int = 1,
        myReview: String? = null,
        reviewRequests: String = firstPage(nextCursor = null),
        reviewRequestedEvents: String = newestPage(olderCursor = null),
        reviewThreads: String = newestPage(olderCursor = null),
    ) =
        """
        {"__typename":"PullRequest","id":"pr-$number","number":$number,"title":"$title","createdAt":"$openedAt",
         "additions":$additions,"deletions":$deletions,"changedFiles":$changedFiles,
         "repository":{"name":"widgets","owner":{"__typename":"Organization","login":"acme"}},
         "author":{"__typename":"User","login":"${author.username}","avatarUrl":"${author.avatarUrl}","name":"${author.name}"},
         "myReviews":{"nodes":[${myReview.orEmpty()}]},
         "commits":{"nodes":[{"commit":{"oid":"first-commit","committedDate":"2026-11-30T00:00:00Z"}}]},
         "reviewRequests":$reviewRequests,
         "reviewRequestedEvents":$reviewRequestedEvents,
         "reviewThreads":$reviewThreads}
    """

    fun review(at: String, onCommit: String) =
        """{"submittedAt":"$at","commit":{"oid":"$onCommit"}}"""

    /** A page of a list read from the start, as reviewRequests is. */
    fun firstPage(nextCursor: String?, vararg nodes: String) =
        """{"pageInfo":{"hasNextPage":${nextCursor != null},"endCursor":${nextCursor?.let { "\"$it\"" }}},"nodes":[${nodes.joinToString()}]}"""

    /**
     * A page of a list read from the end (newest first), as threads, comments and timeline events
     * are.
     */
    fun newestPage(olderCursor: String?, vararg nodes: String) =
        """{"pageInfo":{"hasPreviousPage":${olderCursor != null},"startCursor":${olderCursor?.let { "\"$it\"" }}},"nodes":[${nodes.joinToString()}]}"""

    fun requested(login: String) =
        """{"__typename":"ReviewRequest","requestedReviewer":{"__typename":"User","login":"$login"}}"""

    fun requestEvent(login: String, at: String) =
        """{"__typename":"ReviewRequestedEvent","createdAt":"$at","requestedReviewer":{"__typename":"User","login":"$login"}}"""

    fun comment(author: String, at: String) =
        """{"__typename":"PullRequestReviewComment","author":{"__typename":"User","login":"$author"},"createdAt":"$at"}"""

    /**
     * A thread whose first comment is by [startedBy]; [newest] are its newest comments as GitHub
     * sends them with the CL.
     */
    fun thread(id: String, startedBy: String, vararg newest: String, olderCursor: String? = null) =
        """{"__typename":"PullRequestReviewThread","id":"$id","first":{"nodes":[{"author":{"__typename":"User","login":"$startedBy"}}]},
            "latest":${newestPage(olderCursor, *newest)}}"""
}

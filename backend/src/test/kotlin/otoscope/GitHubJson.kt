package otoscope

import otoscope.types.GitHubUser

/** GitHub GraphQL answers for tests, built from the values a test cares about. */
object GitHubJson {
    /** A search page of pull requests, of [found] in all. */
    fun searchPage(found: Int, hasNextPage: Boolean, endCursor: String?, vararg nodes: String) =
        """{"data":{"search":{"issueCount":$found,"pageInfo":{"hasNextPage":$hasNextPage,"endCursor":${endCursor?.let { "\"$it\"" }}},"nodes":[${nodes.joinToString()}]}}}"""

    /**
     * A pull request in acme/widgets with one commit ("first-commit") from before it was opened. By
     * default no one has reviewed it.
     */
    fun pullRequest(
        number: Int,
        title: String,
        author: GitHubUser,
        openedAt: String,
        additions: Int = 1,
        deletions: Int = 1,
        changedFiles: Int = 1,
        myReview: String? = null,
        updatedAt: String = openedAt,
        latestReviews: String = firstPage(moreCursor = null),
    ) =
        """
        {"__typename":"PullRequest","id":"pr-$number","number":$number,"title":"$title","createdAt":"$openedAt","updatedAt":"$updatedAt",
         "additions":$additions,"deletions":$deletions,"changedFiles":$changedFiles,
         "repository":{"name":"widgets","owner":{"__typename":"Organization","login":"acme"}},
         "author":{"__typename":"User","login":"${author.login}","avatarUrl":"${author.avatarUrl}","name":"${author.name}"},
         "myReviews":{"nodes":[${myReview.orEmpty()}]},
         "commits":{"nodes":[{"commit":{"oid":"first-commit","committedDate":"2026-11-30T00:00:00Z"}}]},
         "latestReviews":$latestReviews}
    """

    fun review(at: String, onCommit: String) =
        """{"submittedAt":"$at","commit":{"oid":"$onCommit"}}"""

    /** A page of a list read from the start, with cursor [moreCursor] if there is more. */
    fun firstPage(moreCursor: String?, vararg nodes: String) =
        """{"pageInfo":{"hasNextPage":${moreCursor != null},"endCursor":${moreCursor?.let { "\"$it\"" }}},"nodes":[${nodes.joinToString()}]}"""

    /** [author]'s latest review, as the pull request's latestReviews lists it. */
    fun latestReview(author: String, at: String) =
        """{"__typename":"PullRequestReview","author":{"__typename":"User","login":"$author"},"submittedAt":"$at"}"""

    fun requested(login: String) =
        """{"__typename":"ReviewRequest","requestedReviewer":{"__typename":"User","login":"$login"}}"""
}

package otoscope

import otoscope.types.GitHubUser

/** GitHub GraphQL answers for tests, built from the values a test cares about. */
object GitHubJson {
    /** GetChangeList's answer: the pull request built by [pullRequest], found by its number. */
    fun repositoryPullRequest(pullRequest: String) =
        """{"data":{"repository":{"pullRequest":$pullRequest}}}"""

    /** A search page of pull requests, of [found] in all. */
    fun searchPage(found: Int, hasNextPage: Boolean, endCursor: String?, vararg nodes: String) =
        """{"data":{"search":{"issueCount":$found,"pageInfo":{"hasNextPage":$hasNextPage,"endCursor":${endCursor?.let { "\"$it\"" }}},"nodes":[${nodes.joinToString()}]}}}"""

    /**
     * A pull request in acme/widgets with one commit ("first-commit") from before it was opened.
     * Set anything else in [build]; by default no one has reviewed it or asked the user to.
     *
     * ```
     * pullRequest(7, "Add a gear", sam, openedAt = "2026-12-01T00:00:00Z") {
     *     userReview = review(at = "2026-12-02T00:00:00Z", onCommit = "first-commit")
     * }
     * ```
     */
    fun pullRequest(
        number: Int,
        title: String,
        author: GitHubUser,
        openedAt: String,
        build: PullRequestBuilder.() -> Unit = {},
    ) = PullRequestBuilder(number, title, author, openedAt).apply(build).toJson()

    class PullRequestBuilder(
        private val number: Int,
        private val title: String,
        private val author: GitHubUser,
        private val openedAt: String,
    ) {
        var additions = 1
        var deletions = 1
        var changedFiles = 1
        var userReview: String? = null
        var updatedAt = openedAt
        var recentReviews = reviewPage(earlierCursor = null)
        var reviewRequested = false
        /** The description, which only GetChangeList's query asks for. */
        var bodyHtml: String? = null

        fun toJson() =
            """
            {"__typename":"PullRequest","id":"pr-$number","number":$number,"title":"$title","createdAt":"$openedAt","updatedAt":"$updatedAt",
             "additions":$additions,"deletions":$deletions,"changedFiles":$changedFiles,
             "repository":{"name":"widgets","owner":{"__typename":"Organization","login":"acme"}},
             "author":{"__typename":"User","login":"${author.login}","avatarUrl":"${author.avatarUrl}","name":"${author.name}"},
             "userReviews":{"nodes":[${userReview.orEmpty()}]},
             "commits":{"nodes":[{"commit":{"oid":"first-commit","committedDate":"2026-11-30T00:00:00Z"}}]},
             "viewerLatestReviewRequest":${if (reviewRequested) """{"id":"request"}""" else "null"},
             ${bodyHtml?.let { """"bodyHTML":"$it",""" }.orEmpty()}
             "recentReviews":$recentReviews}
            """
    }

    fun review(at: String, onCommit: String) =
        """{"submittedAt":"$at","commit":{"oid":"$onCommit"}}"""

    /** A page of reviews, oldest first, with cursor [earlierCursor] if there are earlier ones. */
    fun reviewPage(earlierCursor: String?, vararg reviews: String) =
        """{"__typename":"PullRequestReviewConnection","resumeInfo":{"hasPreviousPage":${earlierCursor != null},"startCursor":${earlierCursor?.let { "\"$it\"" }}},"reviews":[${reviews.joinToString()}]}"""

    /** A review by [author], as a page of reviews lists it. */
    fun reviewBy(author: String, at: String) =
        """{"__typename":"PullRequestReview","author":{"__typename":"User","login":"$author"},"submittedAt":"$at"}"""
}

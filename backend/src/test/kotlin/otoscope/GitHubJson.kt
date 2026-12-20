package otoscope

import kotlinx.serialization.json.Json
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
     * A pull request in acme/widgets with one commit from before it was opened. Set anything else
     * in [build]; by default no one has reviewed it or asked the user to.
     *
     * ```
     * pullRequest(7, "Add a gear", sam, openedAt = "2026-12-01T00:00:00Z") {
     *     userReview = review(at = "2026-12-02T00:00:00Z")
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
             "commits":{"nodes":[{"commit":{"committedDate":"2026-11-30T00:00:00Z"}}]},
             "viewerLatestReviewRequest":${if (reviewRequested) """{"id":"request"}""" else "null"},
             ${bodyHtml?.let { """"bodyHTML":"$it",""" }.orEmpty()}
             "recentReviews":$recentReviews}
            """
    }

    fun review(at: String) = """{"submittedAt":"$at"}"""

    /** A page of reviews, oldest first, with cursor [earlierCursor] if there are earlier ones. */
    fun reviewPage(earlierCursor: String?, vararg reviews: String) =
        """{"__typename":"PullRequestReviewConnection","pageInfo":{"hasPreviousPage":${earlierCursor != null},"startCursor":${earlierCursor?.let { "\"$it\"" }}},"nodes":[${reviews.joinToString()}]}"""

    /** A review by [author], as a page of reviews lists it. */
    fun reviewBy(author: String, at: String) =
        """{"__typename":"PullRequestReview","author":{"__typename":"User","login":"$author"},"submittedAt":"$at"}"""

    /**
     * GetGitHubBranchCommits' answer: a page of the pull request's commits, with where its branch
     * started. [lastReviewedCommit] is the commit of the user's latest review, if they have one.
     */
    fun branchPage(
        baseBranchName: String,
        baseBranchTip: String,
        headCommit: String,
        lastReviewedCommit: String?,
        hasNextPage: Boolean,
        endCursor: String?,
        vararg commits: String,
    ) =
        """{"data":{"repository":{"pullRequest":{"baseRefName":"$baseBranchName","baseRef":{"target":{"oid":"$baseBranchTip"}},"headRefOid":"$headCommit","userReviews":{"nodes":[${lastReviewedCommit?.let { """{"commit":{"oid":"$it"}}""" }.orEmpty()}]},"commits":{"pageInfo":{"hasNextPage":$hasNextPage,"endCursor":${endCursor?.let { "\"$it\"" }}},"nodes":[${commits.joinToString()}]}}}}}"""

    /**
     * A commit of a pull request, with [parentCount] parents, by [author] if they have an account.
     */
    fun branchCommit(
        id: String,
        headline: String,
        madeAt: String,
        author: GitHubUser?,
        authorName: String = "Sam Ortega",
        parentCount: Int = 1,
    ) =
        """{"commit":{"oid":"$id","messageHeadline":${jsonString(headline)},"committedDate":"$madeAt","parents":{"totalCount":$parentCount},"author":{"name":"$authorName","avatarUrl":"https://avatars.example/${author?.login ?: "unlinked"}.png","user":${author?.let { """{"login":"${it.login}"}""" }}}}}"""

    /** GetGitHubReviewThreads' answer: a page of the pull request's threads. */
    fun reviewThreadPage(hasNextPage: Boolean, endCursor: String?, vararg threads: String) =
        """{"data":{"repository":{"pullRequest":{"reviewThreads":{"pageInfo":{"hasNextPage":$hasNextPage,"endCursor":${endCursor?.let { "\"$it\"" }}},"nodes":[${threads.joinToString()}]}}}}}"""

    /** GetGitHubLaterReviewComments' answer: a page of the thread's comments. */
    fun reviewCommentPage(hasNextPage: Boolean, endCursor: String?, vararg comments: String) =
        """{"data":{"node":{"__typename":"PullRequestReviewThread","comments":${commentPage(hasNextPage, endCursor, *comments)}}}}"""

    /**
     * A review thread of [comments], by default on the new side of line 10 of `src/Gear.kt`, still
     * open and not outdated.
     */
    fun reviewThread(
        id: String,
        vararg comments: String,
        outdated: Boolean = false,
        resolved: Boolean = false,
        canResolve: Boolean = true,
        commentsHaveNextPage: Boolean = false,
        commentsEndCursor: String? = null,
    ) =
        """{"__typename":"PullRequestReviewThread","id":"$id","path":"src/Gear.kt","line":${if (outdated) "null" else "10"},"originalLine":10,"diffSide":"RIGHT","isOutdated":$outdated,"isResolved":$resolved,"viewerCanResolve":$canResolve,"comments":${commentPage(commentsHaveNextPage, commentsEndCursor, *comments)}}"""

    /** A review comment by [author], written on commit `commit_$id` and sent unless [draft]. */
    fun reviewComment(
        id: String,
        author: GitHubUser,
        body: String,
        draft: Boolean = false,
        createdAt: String = "2026-12-01T00:00:00Z",
    ) =
        """{"__typename":"PullRequestReviewComment","id":"$id","body":${jsonString(body)},"bodyHTML":"<p>${body.lines().first()}</p>","createdAt":"$createdAt","state":"${if (draft) "PENDING" else "SUBMITTED"}","originalCommit":{"oid":"commit_$id"},"author":{"__typename":"User","login":"${author.login}","avatarUrl":"${author.avatarUrl}","name":"${author.name}"}}"""

    private fun commentPage(hasNextPage: Boolean, endCursor: String?, vararg comments: String) =
        """{"__typename":"PullRequestReviewCommentConnection","pageInfo":{"hasNextPage":$hasNextPage,"endCursor":${endCursor?.let { "\"$it\"" }}},"nodes":[${comments.joinToString()}]}"""

    private fun jsonString(text: String) = Json.encodeToString(text)
}

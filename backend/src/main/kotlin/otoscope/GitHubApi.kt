package otoscope

import com.apollographql.apollo.ApolloClient
import com.apollographql.apollo.api.Optional
import com.apollographql.apollo.api.Query
import com.apollographql.apollo.exception.ApolloHttpException
import com.apollographql.ktor.http.KtorHttpEngine
import io.ktor.client.HttpClient
import io.ktor.http.HttpStatusCode
import java.time.Instant
import otoscope.github.graphql.GetGitHubBranchCommitsQuery
import otoscope.github.graphql.GetGitHubEarlierReviewsQuery
import otoscope.github.graphql.GetGitHubLaterReviewCommentsQuery
import otoscope.github.graphql.GetGitHubPullRequestQuery
import otoscope.github.graphql.GetGitHubRepositoryQuery
import otoscope.github.graphql.GetGitHubReviewThreadsQuery
import otoscope.github.graphql.GetGitHubViewerQuery
import otoscope.github.graphql.SearchGitHubPullRequestsQuery
import otoscope.github.graphql.fragment.GitHubPullRequest
import otoscope.github.graphql.fragment.GitHubReviewPage
import otoscope.threads.ReviewThread
import otoscope.types.ChangeListBranch
import otoscope.types.ChangeListCommit
import otoscope.types.ChangeListDetails
import otoscope.types.ChangeListFacts
import otoscope.types.ChangeListId
import otoscope.types.ChangeListPage
import otoscope.types.GitHubUser

/**
 * GitHub's GraphQL API, called with a user's access token. Nothing is cached, so losing access on
 * GitHub takes effect on the next call. Throws [NotSignedIn] if GitHub rejects the token.
 *
 * ```
 * val github = GitHubApi(http)
 * val me: GitHubUser = github.viewer(accessToken).user
 * val firstPage = github.listChangeLists(user, resumeToken = null)
 * val details = github.fetchChangeList(user, ChangeListId("acme", "widgets", 1))
 * ```
 */
class GitHubApi(http: HttpClient) {
    private val apollo =
        ApolloClient.Builder()
            .serverUrl("https://api.github.com/graphql")
            .httpEngine(KtorHttpEngine(http))
            .build()

    /** The token's owner: their GitHub user ID, and how to show them. */
    data class Viewer(val id: Long, val user: GitHubUser)

    suspend fun viewer(accessToken: String): Viewer {
        val viewer = query(accessToken, GetGitHubViewerQuery()).viewer
        val id =
            checkNotNull(viewer.databaseId) { "GitHub didn't send ${viewer.login}'s ID" }.toLong()
        return Viewer(
            id,
            GitHubUser(login = viewer.login, name = viewer.name, avatarUrl = viewer.avatarUrl),
        )
    }

    /**
     * One page of the CLs the user is asked to review or has reviewed: up to 50, most recently
     * updated first. `resumeToken` came from the previous page; null if requesting the first page.
     */
    suspend fun listChangeLists(user: UserTokens, resumeToken: String?): ChangeListPage {
        val results =
            query(
                    user.accessToken,
                    SearchGitHubPullRequestsQuery(
                        SEARCH,
                        user.login,
                        Optional.presentIfNotNull(resumeToken),
                    ),
                )
                .search
        val changeLists =
            results.nodes
                .orEmpty()
                .mapNotNull { it?.onPullRequest?.gitHubPullRequest }
                .map { pullRequest ->
                    val authorCommentedAt = fetchAuthorCommentedAt(user.accessToken, pullRequest)
                    ChangeListFacts.fromPullRequest(user.login, pullRequest, authorCommentedAt)
                }
        return ChangeListPage(
            changeLists = changeLists,
            resumeToken = results.pageInfo.endCursor.takeIf { results.pageInfo.hasNextPage },
            searchLimitReached = results.issueCount > SEARCH_LIMIT,
        )
    }

    /** The CL, or null if it doesn't exist or the user can't see it. */
    suspend fun fetchChangeList(user: UserTokens, id: ChangeListId): ChangeListDetails? {
        val pullRequestAndBody =
            query(
                    user.accessToken,
                    GetGitHubPullRequestQuery(
                        id.owner,
                        id.repo,
                        id.number,
                        user.login,
                    ),
                )
                .repository
                ?.pullRequest ?: return null
        val pullRequest = pullRequestAndBody.gitHubPullRequest
        val authorCommentedAt = fetchAuthorCommentedAt(user.accessToken, pullRequest)
        return ChangeListDetails(
            ChangeListFacts.fromPullRequest(user.login, pullRequest, authorCommentedAt),
            pullRequestAndBody.bodyHTML,
        )
    }

    /**
     * The CL's commits, oldest first, and where its branch started. Null if the CL doesn't exist or
     * the user can't see it.
     */
    suspend fun fetchChangeListBranch(user: UserTokens, id: ChangeListId): ChangeListBranch? {
        val commits = mutableListOf<ChangeListCommit>()
        var firstPage: GetGitHubBranchCommitsQuery.PullRequest? = null
        var commitsCursor: String? = null
        do {
            val pullRequest =
                query(
                        user.accessToken,
                        GetGitHubBranchCommitsQuery(
                            id.owner,
                            id.repo,
                            id.number,
                            user.login,
                            Optional.presentIfNotNull(commitsCursor),
                        ),
                    )
                    .repository
                    ?.pullRequest ?: return null
            firstPage = firstPage ?: pullRequest
            for (node in pullRequest.commits.nodes.orEmpty().filterNotNull()) {
                val commit = node.commit
                val author =
                    checkNotNull(commit.author) { "GitHub didn't send ${commit.oid}'s author" }
                commits +=
                    ChangeListCommit(
                        id = commit.oid.toString(),
                        isMerge = commit.parents.totalCount > 1,
                        headline = commit.messageHeadline,
                        author =
                            GitHubUser(
                                // A commit's author may have no GitHub account.
                                login = author.user?.login ?: author.name.orEmpty(),
                                name = author.name,
                                avatarUrl = author.avatarUrl.toString(),
                            ),
                        madeAt = Instant.parse(commit.committedDate.toString()),
                    )
            }
            val pageInfo = pullRequest.commits.pageInfo
            commitsCursor = pageInfo.endCursor.takeIf { pageInfo.hasNextPage }
        } while (commitsCursor != null)
        val branch = checkNotNull(firstPage)
        return ChangeListBranch(
            baseBranchName = branch.baseRefName,
            baseBranchTip =
                checkNotNull(branch.baseRef?.target) { "${branch.baseRefName} has gone" }
                    .oid
                    .toString(),
            headCommit = branch.headRefOid.toString(),
            commits = commits,
            lastReviewedCommit = branch.userReviews?.nodes?.lastOrNull()?.commit?.oid?.toString(),
        )
    }

    /**
     * Every review thread of the CL, with all its comments, the user's pending ones included. Null
     * if the CL doesn't exist or the user can't see it.
     */
    suspend fun fetchReviewThreads(user: UserTokens, id: ChangeListId): List<ReviewThread>? {
        val reviewThreads = mutableListOf<ReviewThread>()
        var threadsCursor: String? = null
        do {
            val threadPage =
                query(
                        user.accessToken,
                        GetGitHubReviewThreadsQuery(
                            id.owner,
                            id.repo,
                            id.number,
                            Optional.presentIfNotNull(threadsCursor),
                        ),
                    )
                    .repository
                    ?.pullRequest
                    ?.reviewThreads ?: return null
            for (node in threadPage.nodes.orEmpty().filterNotNull()) {
                val thread = node.gitHubReviewThread
                var commentPage = thread.comments.gitHubReviewCommentPage
                val comments = commentPage.nodes.orEmpty().filterNotNull().toMutableList()
                while (commentPage.pageInfo.hasNextPage) {
                    val laterComments =
                        query(
                                user.accessToken,
                                GetGitHubLaterReviewCommentsQuery(
                                    thread.id,
                                    checkNotNull(commentPage.pageInfo.endCursor),
                                ),
                            )
                            .node
                            ?.onPullRequestReviewThread
                            ?.comments
                    commentPage =
                        checkNotNull(laterComments) { "Review thread ${thread.id} has gone" }
                            .gitHubReviewCommentPage
                    comments += commentPage.nodes.orEmpty().filterNotNull()
                }
                reviewThreads += ReviewThread.fromGitHub(thread, comments)
            }
            threadsCursor = threadPage.pageInfo.endCursor.takeIf { threadPage.pageInfo.hasNextPage }
        } while (threadsCursor != null)
        return reviewThreads
    }

    /**
     * The repo's `owner/name` as GitHub spells it, or null if it doesn't exist or the user can't
     * see it.
     */
    suspend fun fetchRepositoryFullName(accessToken: String, owner: String, repo: String): String? =
        query(accessToken, GetGitHubRepositoryQuery(owner, repo)).repository?.nameWithOwner

    /**
     * When [pullRequest]'s author last submitted a review, such as a reply to a thread, after the
     * user's own latest review. Null if they haven't, or the user hasn't reviewed.
     */
    private suspend fun fetchAuthorCommentedAt(
        accessToken: String,
        pullRequest: GitHubPullRequest,
    ): Instant? {
        val authorLogin = pullRequest.author?.login ?: return null
        val userReviewedAt =
            pullRequest.userReviews?.nodes?.lastOrNull()?.submittedAt?.let { Instant.parse(it) }
                ?: return null
        var reviewPage = pullRequest.recentReviews?.gitHubReviewPage ?: return null
        var authorReviewedAt = reviewPage.lastReviewAt(authorLogin)
        // Reviews from before the user's can't be replies to it, so stop on reaching it.
        while (
            authorReviewedAt == null &&
                reviewPage.pageInfo.hasPreviousPage &&
                !reviewPage.reachesBackTo(userReviewedAt)
        ) {
            val earlierReviews =
                query(
                        accessToken,
                        GetGitHubEarlierReviewsQuery(
                            pullRequest.id,
                            checkNotNull(reviewPage.pageInfo.startCursor),
                        ),
                    )
                    .node
                    ?.onPullRequest
                    ?.reviews
            reviewPage =
                checkNotNull(earlierReviews) { "Pull request ${pullRequest.number} has gone" }
                    .gitHubReviewPage
            authorReviewedAt = reviewPage.lastReviewAt(authorLogin)
        }
        return authorReviewedAt?.takeIf { it.isAfter(userReviewedAt) }
    }

    /** When [login] last submitted a review on this page, if they did. */
    private fun GitHubReviewPage.lastReviewAt(login: String) =
        nodes
            .orEmpty()
            .lastOrNull {
                it?.submittedAt != null && it.author?.login.equals(login, ignoreCase = true)
            }
            ?.submittedAt
            ?.let { Instant.parse(it) }

    /** True if this page has a review submitted at or before [time]. */
    private fun GitHubReviewPage.reachesBackTo(time: Instant) =
        nodes.orEmpty().any { review ->
            review?.submittedAt?.let { !Instant.parse(it).isAfter(time) } ?: false
        }

    private suspend fun <D : Query.Data> query(accessToken: String, query: Query<D>): D {
        val response =
            apollo.query(query).addHttpHeader("Authorization", "Bearer $accessToken").execute()
        response.exception?.let { exception ->
            if (
                exception is ApolloHttpException &&
                    exception.statusCode == HttpStatusCode.Unauthorized.value
            )
                throw NotSignedIn("GitHub rejected the token")
            throw exception
        }
        // Something GitHub can't find, or the user can't see, is left null in the data.
        val errors =
            response.errors.orEmpty().filter { it.nonStandardFields?.get("type") != "NOT_FOUND" }
        if (errors.isNotEmpty())
            error("GitHub GraphQL errors: ${errors.joinToString { it.message }}")
        return checkNotNull(response.data) { "GitHub GraphQL returned no data" }
    }

    private companion object {
        // The CLs the user is asked to review or has reviewed. OR needs search type
        // ISSUE_ADVANCED; the older ISSUE type returns nothing for it (found in M0).
        const val SEARCH =
            "is:open is:pr (user-review-requested:@me OR reviewed-by:@me) sort:updated-desc"

        // GitHub search returns at most 1,000 results:
        // https://docs.github.com/en/graphql/reference/search
        const val SEARCH_LIMIT = 1000
    }
}

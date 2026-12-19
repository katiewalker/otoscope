package otoscope

import com.apollographql.apollo.ApolloClient
import com.apollographql.apollo.api.Optional
import com.apollographql.apollo.api.Query
import com.apollographql.apollo.exception.ApolloHttpException
import com.apollographql.ktor.http.KtorHttpEngine
import io.ktor.client.HttpClient
import io.ktor.http.HttpStatusCode
import java.time.Instant
import otoscope.github.graphql.GetGitHubEarlierReviewsQuery
import otoscope.github.graphql.GetGitHubPullRequestQuery
import otoscope.github.graphql.GetGitHubViewerQuery
import otoscope.github.graphql.SearchGitHubPullRequestsQuery
import otoscope.github.graphql.fragment.GitHubPullRequest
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
     * When [pullRequest]'s author last submitted a review, such as a reply to a thread, after the
     * user's own latest review. Null if they haven't, or the user hasn't reviewed. Reads reviews
     * newest first, fetching earlier ones only until it reaches the user's review.
     */
    private suspend fun fetchAuthorCommentedAt(
        accessToken: String,
        pullRequest: GitHubPullRequest,
    ): Instant? {
        val authorLogin = pullRequest.author?.login ?: return null
        val myReviewedAt =
            pullRequest.myReviews?.nodes?.lastOrNull()?.submittedAt?.let { Instant.parse(it) }
                ?: return null
        var reviewPage = pullRequest.recentReviews?.gitHubReviewPage ?: return null
        while (true) {
            val reviews =
                reviewPage.nodes.orEmpty().filterNotNull().mapNotNull { review ->
                    review.submittedAt?.let { review.author?.login to Instant.parse(it) }
                }
            val authorReviewedAt =
                reviews
                    .lastOrNull { (login, _) -> login.equals(authorLogin, ignoreCase = true) }
                    ?.second
            val earlierCursor =
                reviewPage.pageInfo.startCursor.takeIf {
                    reviewPage.pageInfo.hasPreviousPage &&
                        authorReviewedAt == null &&
                        reviews.all { (_, at) -> at.isAfter(myReviewedAt) }
                }
            if (earlierCursor == null) return authorReviewedAt?.takeIf { it.isAfter(myReviewedAt) }
            reviewPage =
                checkNotNull(
                        query(
                                accessToken,
                                GetGitHubEarlierReviewsQuery(pullRequest.id, earlierCursor),
                            )
                            .node
                            ?.onPullRequest
                            ?.reviews,
                    ) {
                        "Pull request ${pullRequest.number} has gone"
                    }
                    .gitHubReviewPage
        }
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

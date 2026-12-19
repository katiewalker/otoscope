package otoscope

import com.apollographql.apollo.ApolloClient
import com.apollographql.apollo.api.Optional
import com.apollographql.apollo.api.Query
import com.apollographql.apollo.exception.ApolloHttpException
import com.apollographql.ktor.http.KtorHttpEngine
import io.ktor.client.HttpClient
import io.ktor.http.HttpStatusCode
import otoscope.api.model.ChangeListRef
import otoscope.api.model.Person
import otoscope.github.graphql.GitHubMoreLatestReviewsQuery
import otoscope.github.graphql.GitHubPullRequestByNumberQuery
import otoscope.github.graphql.GitHubSearchPullRequestsQuery
import otoscope.github.graphql.GitHubViewerQuery
import otoscope.github.graphql.fragment.GitHubLatestReview
import otoscope.github.graphql.fragment.GitHubPullRequest
import otoscope.types.ChangeListDetails
import otoscope.types.ChangeListFacts
import otoscope.types.ChangeListPage

/**
 * GitHub's GraphQL API, called with a user's access token. Nothing is cached, so losing access on
 * GitHub takes effect on the next call. Throws [NotSignedIn] if GitHub rejects the token, and
 * [NotFound] if the user can't see what they asked for.
 *
 * ```
 * val github = GitHubApi(http)
 * val me: Person = github.viewer(accessToken).person
 * val firstPage = github.listChangeLists(user, resumeToken = null)
 * val cl = github.getChangeList(user, ChangeListRef("acme", "widgets", 1))
 * ```
 */
class GitHubApi(http: HttpClient) {
    private val apollo =
        ApolloClient.Builder()
            .serverUrl("https://api.github.com/graphql")
            .httpEngine(KtorHttpEngine(http))
            .build()

    /** The token's owner: their GitHub user ID, and how to show them. */
    data class Viewer(val id: Long, val person: Person)

    suspend fun viewer(accessToken: String): Viewer {
        val viewer = query(accessToken, GitHubViewerQuery()).viewer
        val id =
            checkNotNull(viewer.databaseId) { "GitHub didn't send ${viewer.login}'s ID" }.toLong()
        return Viewer(
            id,
            Person(username = viewer.login, name = viewer.name, avatarUrl = viewer.avatarUrl),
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
                    GitHubSearchPullRequestsQuery(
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
                    val latestReviews = fetchAllLatestReviews(user.accessToken, pullRequest)
                    ChangeListFacts.fromPullRequest(user.login, pullRequest, latestReviews)
                }
        return ChangeListPage(
            changeLists = changeLists,
            resumeToken = results.pageInfo.endCursor.takeIf { results.pageInfo.hasNextPage },
            searchLimitReached = results.issueCount > SEARCH_LIMIT,
        )
    }

    suspend fun getChangeList(user: UserTokens, ref: ChangeListRef): ChangeListDetails {
        val pullRequestAndBody =
            query(
                    user.accessToken,
                    GitHubPullRequestByNumberQuery(
                        ref.owner,
                        ref.repo,
                        ref.changeListNumber,
                        user.login,
                    ),
                )
                .repository
                ?.pullRequest
                ?: throw NotFound("No CL ${ref.owner}/${ref.repo}#${ref.changeListNumber}")
        val pullRequest = pullRequestAndBody.gitHubPullRequest
        val latestReviews = fetchAllLatestReviews(user.accessToken, pullRequest)
        return ChangeListDetails(
            ChangeListFacts.fromPullRequest(user.login, pullRequest, latestReviews),
            pullRequestAndBody.bodyHTML,
        )
    }

    /** All of [pullRequest]'s latest reviews, fetching the rest when GitHub sent only 100. */
    private suspend fun fetchAllLatestReviews(
        accessToken: String,
        pullRequest: GitHubPullRequest,
    ): List<GitHubLatestReview> {
        val firstPage = pullRequest.latestReviews
        val reviews =
            firstPage?.nodes.orEmpty().mapNotNull { it?.gitHubLatestReview }.toMutableList()
        var nextPageCursor = firstPage?.pageInfo?.run { endCursor.takeIf { hasNextPage } }
        while (nextPageCursor != null) {
            val nextPage =
                checkNotNull(
                    query(accessToken, GitHubMoreLatestReviewsQuery(pullRequest.id, nextPageCursor))
                        .node
                        ?.onPullRequest
                        ?.latestReviews,
                ) {
                    "Pull request ${pullRequest.number} has gone"
                }
            reviews += nextPage.nodes.orEmpty().mapNotNull { it?.gitHubLatestReview }
            nextPageCursor = nextPage.pageInfo.run { endCursor.takeIf { hasNextPage } }
        }
        return reviews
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
        // A repo or pull request the user can't see comes back as null data plus a NOT_FOUND error;
        // callers turn the null into NotFound.
        // GitHub puts "type" at the top level of each error, which Apollo keeps in
        // nonStandardFields.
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

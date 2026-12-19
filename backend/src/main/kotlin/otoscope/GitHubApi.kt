package otoscope

import com.apollographql.apollo.ApolloClient
import com.apollographql.apollo.api.Optional
import com.apollographql.apollo.api.Query
import com.apollographql.apollo.exception.ApolloHttpException
import com.apollographql.ktor.http.KtorHttpEngine
import io.ktor.client.HttpClient
import io.ktor.http.HttpStatusCode
import otoscope.api.model.Person
import otoscope.github.graphql.GitHubMoreLatestReviewsQuery
import otoscope.github.graphql.GitHubSearchPullRequestsQuery
import otoscope.github.graphql.GitHubViewerQuery
import otoscope.github.graphql.fragment.GitHubLatestReview
import otoscope.github.graphql.fragment.GitHubPullRequest
import otoscope.types.ChangeListFacts
import otoscope.types.ChangeListPage

/**
 * GitHub's GraphQL API, called with a user's access token. Nothing is cached, so losing access on
 * GitHub takes effect on the next call. Throws [NotSignedIn] if GitHub rejects the token.
 *
 * ```
 * val github = GitHubApi(http)
 * val me: Person = github.viewer(accessToken).person
 * val firstPage = github.listChangeLists(user, resumeToken = null)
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
     * updated first, with the ones they're asked to review coming before the rest. `resumeToken`
     * came from the previous page; null if requesting the first page.
     */
    suspend fun listChangeLists(user: UserTokens, resumeToken: String?): ChangeListPage {
        val position = resumeToken?.let(SearchPosition::parse) ?: SearchPosition(Search.REQUESTED)
        val results =
            query(
                    user.accessToken,
                    GitHubSearchPullRequestsQuery(
                        position.search.query,
                        user.login,
                        Optional.presentIfNotNull(position.cursor),
                    ),
                )
                .search
        val changeLists =
            results.nodes
                .orEmpty()
                .mapNotNull { it?.onPullRequest?.gitHubPullRequest }
                .map { pullRequest ->
                    val latestReviews = fetchAllLatestReviews(user.accessToken, pullRequest)
                    ChangeListFacts.fromPullRequest(
                        user.login,
                        pullRequest,
                        reviewRequested = position.search == Search.REQUESTED,
                        latestReviews,
                    )
                }
        val nextPosition =
            if (results.pageInfo.hasNextPage) position.copy(cursor = results.pageInfo.endCursor)
            else position.search.nextSearch?.let { SearchPosition(it) }
        // Go straight on to the next search rather than send an empty page.
        if (changeLists.isEmpty() && !results.pageInfo.hasNextPage && nextPosition != null)
            return listChangeLists(user, nextPosition.toString())
        return ChangeListPage(
            changeLists = changeLists,
            resumeToken = nextPosition?.toString(),
            searchLimitReached = results.issueCount > SEARCH_LIMIT,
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
        response.errors
            ?.takeIf { it.isNotEmpty() }
            ?.let { errors ->
                error("GitHub GraphQL errors: ${errors.joinToString { it.message }}")
            }
        return checkNotNull(response.data) { "GitHub GraphQL returned no data" }
    }

    /**
     * The GitHub searches that find the user's CLs. listChangeLists runs them in order, and its
     * `resumeToken` says which search to carry on with, so callers never choose one.
     */
    private enum class Search(val query: String) {
        /** CLs the user is asked to review. */
        REQUESTED("is:open is:pr user-review-requested:@me sort:updated-desc"),

        /**
         * CLs the user has reviewed, which may be back for another round. Leaves out the ones
         * REQUESTED already listed.
         */
        REVIEWED("is:open is:pr reviewed-by:@me -user-review-requested:@me sort:updated-desc");

        /** The search to run when this one runs out, or null for the last. */
        val nextSearch: Search?
            get() = entries.getOrNull(ordinal + 1)
    }

    /** Where to carry on listing: a search, and GitHub's cursor in it (null for its start). */
    private data class SearchPosition(val search: Search, val cursor: String? = null) {
        override fun toString() = "${search.name}:${cursor.orEmpty()}"

        companion object {
            fun parse(token: String): SearchPosition {
                val (name, cursor) = token.split(":", limit = 2)
                return SearchPosition(Search.valueOf(name), cursor.ifEmpty { null })
            }
        }
    }

    private companion object {
        // GitHub search returns at most 1,000 results:
        // https://docs.github.com/en/graphql/reference/search
        const val SEARCH_LIMIT = 1000
    }
}

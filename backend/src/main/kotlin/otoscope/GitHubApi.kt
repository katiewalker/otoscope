package otoscope

import com.apollographql.apollo.ApolloClient
import com.apollographql.apollo.api.Optional
import com.apollographql.apollo.api.Query
import com.apollographql.apollo.exception.ApolloHttpException
import com.apollographql.ktor.http.KtorHttpEngine
import io.ktor.client.HttpClient
import io.ktor.http.HttpStatusCode
import otoscope.github.graphql.GitHubMoreReviewCommentsQuery
import otoscope.github.graphql.GitHubMoreReviewRequestedEventsQuery
import otoscope.github.graphql.GitHubMoreReviewRequestsQuery
import otoscope.github.graphql.GitHubMoreReviewThreadsQuery
import otoscope.github.graphql.GitHubPullRequestQuery
import otoscope.github.graphql.GitHubSearchPullRequestsQuery
import otoscope.github.graphql.GitHubViewerQuery
import otoscope.github.graphql.fragment.GitHubPullRequestFields
import otoscope.github.graphql.fragment.GitHubReviewCommentFields
import otoscope.github.graphql.fragment.GitHubReviewRequestFields
import otoscope.github.graphql.fragment.GitHubReviewRequestedEventFields
import otoscope.github.graphql.fragment.GitHubReviewThreadFields

/**
 * GitHub's GraphQL API, called with a user's access token. Nothing is cached, so losing access on
 * GitHub takes effect on the next call. Throws [NotSignedIn] if GitHub rejects the token, and
 * [NotFound] if the user can't see what they asked for.
 *
 * ```
 * val github = GitHubApi(http)
 * val me: GitHubUser = github.viewer(accessToken).user
 * val firstPage = github.listChangeLists(user, resumeToken = null)
 * val cl = github.getChangeList(user, ChangeListId("acme", "widgets", 1))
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
        val viewer = query(accessToken, GitHubViewerQuery()).viewer
        val id =
            checkNotNull(viewer.databaseId) { "GitHub didn't send ${viewer.login}'s ID" }.toLong()
        return Viewer(
            id,
            GitHubUser(login = viewer.login, name = viewer.name, avatarUrl = viewer.avatarUrl),
        )
    }

    /**
     * One page of the CLs the user is asked to review or has reviewed: up to 50, most recently
     * updated first. [resumeToken] is the previous page's, or null for the first page.
     */
    data class ChangeListPage(
        val changeLists: List<ChangeListFacts>,
        /** Pass to [listChangeLists] for the next page. Null on the last page. */
        val resumeToken: String?,
        /** GitHub found more CLs than its search returns, so some can't be listed. */
        val searchLimitReached: Boolean,
    )

    suspend fun listChangeLists(user: UserTokens, resumeToken: String?): ChangeListPage {
        val search =
            query(
                    user.accessToken,
                    GitHubSearchPullRequestsQuery(
                        SEARCH,
                        user.login,
                        Optional.presentIfNotNull(resumeToken),
                    ),
                )
                .search
        return ChangeListPage(
            changeLists =
                search.nodes
                    .orEmpty()
                    .mapNotNull { it?.onPullRequest?.gitHubPullRequestFields }
                    .map { facts(user, it) },
            resumeToken = search.pageInfo.endCursor.takeIf { search.pageInfo.hasNextPage },
            searchLimitReached = search.issueCount > SEARCH_LIMIT,
        )
    }

    /** One CL: the user's facts about it, and its description as HTML. */
    data class ChangeListDetails(val facts: ChangeListFacts, val descriptionHtml: String)

    suspend fun getChangeList(user: UserTokens, id: ChangeListId): ChangeListDetails {
        val pr =
            query(
                    user.accessToken,
                    GitHubPullRequestQuery(id.owner, id.repo, id.number, user.login),
                )
                .repository
                ?.pullRequest ?: throw NotFound("No CL ${id.owner}/${id.repo}#${id.number}")
        return ChangeListDetails(facts(user, pr.gitHubPullRequestFields), pr.bodyHTML)
    }

    /** The CL's facts, after fetching the rest of any list GitHub cut off at 100 items. */
    private suspend fun facts(user: UserTokens, pr: GitHubPullRequestFields): ChangeListFacts {
        val token = user.accessToken
        val requests = allReviewRequests(token, pr)
        val events = allReviewRequestedEvents(token, pr)
        val threads = allReviewThreads(token, pr)
        val fullThreads = threads.map {
            ChangeListFacts.Thread(
                startedBy = it.first.nodes?.firstOrNull()?.author?.login,
                comments = comments(token, it),
            )
        }
        return ChangeListFacts.fromPullRequestFields(user.login, pr, requests, events, fullThreads)
    }

    private suspend fun allReviewRequests(
        token: String,
        pr: GitHubPullRequestFields,
    ): List<GitHubReviewRequestFields> =
        pr.reviewRequests.let { list ->
            allPages(
                list?.nodes.orEmpty().mapNotNull { it?.gitHubReviewRequestFields },
                list?.pageInfo?.run { endCursor.takeIf { hasNextPage } },
            ) { after ->
                val more =
                    checkNotNull(
                        query(token, GitHubMoreReviewRequestsQuery(pr.id, after))
                            .node
                            ?.onPullRequest
                            ?.reviewRequests,
                        { gone(pr) },
                    )
                Page(
                    more.nodes.orEmpty().mapNotNull { it?.gitHubReviewRequestFields },
                    more.pageInfo.run { endCursor.takeIf { hasNextPage } },
                )
            }
        }

    private suspend fun allReviewRequestedEvents(
        token: String,
        pr: GitHubPullRequestFields,
    ): List<GitHubReviewRequestedEventFields> =
        pr.reviewRequestedEvents.let { list ->
            allPages(
                list.nodes.orEmpty().mapNotNull {
                    it?.onReviewRequestedEvent?.gitHubReviewRequestedEventFields
                },
                list.pageInfo.run { startCursor.takeIf { hasPreviousPage } },
            ) { before ->
                val more =
                    checkNotNull(
                        query(token, GitHubMoreReviewRequestedEventsQuery(pr.id, before))
                            .node
                            ?.onPullRequest
                            ?.timelineItems,
                        { gone(pr) },
                    )
                Page(
                    more.nodes.orEmpty().mapNotNull {
                        it?.onReviewRequestedEvent?.gitHubReviewRequestedEventFields
                    },
                    more.pageInfo.run { startCursor.takeIf { hasPreviousPage } },
                )
            }
        }

    private suspend fun allReviewThreads(
        token: String,
        pr: GitHubPullRequestFields,
    ): List<GitHubReviewThreadFields> =
        pr.reviewThreads.let { list ->
            allPages(
                list.nodes.orEmpty().mapNotNull { it?.gitHubReviewThreadFields },
                list.pageInfo.run { startCursor.takeIf { hasPreviousPage } },
            ) { before ->
                val more =
                    checkNotNull(
                        query(token, GitHubMoreReviewThreadsQuery(pr.id, before))
                            .node
                            ?.onPullRequest
                            ?.reviewThreads,
                        { gone(pr) },
                    )
                Page(
                    more.nodes.orEmpty().mapNotNull { it?.gitHubReviewThreadFields },
                    more.pageInfo.run { startCursor.takeIf { hasPreviousPage } },
                )
            }
        }

    private fun gone(pr: GitHubPullRequestFields) = "Pull request ${pr.number} has gone"

    private suspend fun comments(
        token: String,
        thread: GitHubReviewThreadFields,
    ): List<GitHubReviewCommentFields> =
        thread.latest.let { list ->
            allPages(
                list.nodes.orEmpty().mapNotNull { it?.gitHubReviewCommentFields },
                list.pageInfo.run { startCursor.takeIf { hasPreviousPage } },
            ) { before ->
                val more =
                    checkNotNull(
                        query(token, GitHubMoreReviewCommentsQuery(thread.id, before))
                            .node
                            ?.onPullRequestReviewThread
                            ?.comments,
                    ) {
                        "Thread ${thread.id} has gone"
                    }
                Page(
                    more.nodes.orEmpty().mapNotNull { it?.gitHubReviewCommentFields },
                    more.pageInfo.run { startCursor.takeIf { hasPreviousPage } },
                )
            }
        }

    /** One page of a GitHub list, and the cursor for the rest if there is more. */
    private class Page<T>(val items: List<T>, val more: String?)

    /** [items] plus the rest of the list, fetched page by page from cursor [more]. */
    private suspend fun <T> allPages(
        items: List<T>,
        more: String?,
        fetch: suspend (cursor: String) -> Page<T>,
    ): List<T> {
        val all = items.toMutableList()
        var cursor = more
        while (cursor != null) {
            val page = fetch(cursor)
            all += page.items
            cursor = page.more
        }
        return all
    }

    private suspend fun <D : Query.Data> query(accessToken: String, query: Query<D>): D {
        val response =
            apollo.query(query).addHttpHeader("Authorization", "Bearer $accessToken").execute()
        response.exception?.let { e ->
            if (e is ApolloHttpException && e.statusCode == HttpStatusCode.Unauthorized.value)
                throw NotSignedIn("GitHub rejected the token")
            throw e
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
        // ISSUE_ADVANCED is needed: the older ISSUE type returns nothing for this query (found in
        // M0).
        const val SEARCH =
            "is:open is:pr (review-requested:@me OR reviewed-by:@me) sort:updated-desc"
        // GitHub search returns at most 1,000 results:
        // https://docs.github.com/en/graphql/reference/search
        const val SEARCH_LIMIT = 1000
    }
}

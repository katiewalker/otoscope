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
import otoscope.github.graphql.GitHubMoreReviewCommentsQuery
import otoscope.github.graphql.GitHubMoreReviewRequestedEventsQuery
import otoscope.github.graphql.GitHubMoreReviewRequestsQuery
import otoscope.github.graphql.GitHubMoreReviewThreadsQuery
import otoscope.github.graphql.GitHubPullRequestQuery
import otoscope.github.graphql.GitHubSearchPullRequestsQuery
import otoscope.github.graphql.GitHubViewerQuery
import otoscope.github.graphql.fragment.GitHubPullRequestFields
import otoscope.github.graphql.fragment.GitHubReviewCommentFields
import otoscope.github.graphql.fragment.GitHubReviewRequestedEventFields
import otoscope.github.graphql.fragment.GitHubReviewThreadFields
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
     * updated first, with the ones they're asked to review coming before the rest. `resumeToken`
     * came from the previous page; null if requesting the first page.
     */
    suspend fun listChangeLists(user: UserTokens, resumeToken: String?): ChangeListPage {
        val position = resumeToken?.let(SearchPosition::parse) ?: SearchPosition(Search.REQUESTED)
        val search =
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
            search.nodes
                .orEmpty()
                .mapNotNull { it?.onPullRequest?.gitHubPullRequestFields }
                .map { facts(user, it, reviewRequested = position.search == Search.REQUESTED) }
        val next =
            if (search.pageInfo.hasNextPage) position.copy(cursor = search.pageInfo.endCursor)
            else position.search.next?.let { SearchPosition(it) }
        // Go straight on to the next search rather than send an empty page.
        if (changeLists.isEmpty() && !search.pageInfo.hasNextPage && next != null)
            return listChangeLists(user, next.toString())
        return ChangeListPage(
            changeLists = changeLists,
            resumeToken = next?.toString(),
            searchLimitReached = search.issueCount > SEARCH_LIMIT,
        )
    }

    suspend fun getChangeList(user: UserTokens, ref: ChangeListRef): ChangeListDetails {
        val pr =
            query(
                    user.accessToken,
                    GitHubPullRequestQuery(ref.owner, ref.repo, ref.changeListNumber, user.login),
                )
                .repository
                ?.pullRequest
                ?: throw NotFound("No CL ${ref.owner}/${ref.repo}#${ref.changeListNumber}")
        val fields = pr.gitHubPullRequestFields
        val requests =
            allPages(
                pr.reviewRequests?.nodes.orEmpty().mapNotNull { it?.gitHubReviewRequestFields },
                pr.reviewRequests?.pageInfo?.run { endCursor.takeIf { hasNextPage } },
            ) { after ->
                val more =
                    checkNotNull(
                        query(user.accessToken, GitHubMoreReviewRequestsQuery(fields.id, after))
                            .node
                            ?.onPullRequest
                            ?.reviewRequests,
                    ) {
                        "Pull request ${fields.number} has gone"
                    }
                Page(
                    more.nodes.orEmpty().mapNotNull { it?.gitHubReviewRequestFields },
                    more.pageInfo.run { endCursor.takeIf { hasNextPage } },
                )
            }
        val reviewRequested = requests.any {
            it.requestedReviewer?.onUser?.login.equals(user.login, true)
        }
        return ChangeListDetails(
            facts(user, fields, reviewRequested),
            pr.bodyHTML,
        )
    }

    /** The CL's facts, after fetching the rest of any list GitHub cut off at 100 items. */
    private suspend fun facts(
        user: UserTokens,
        pr: GitHubPullRequestFields,
        reviewRequested: Boolean,
    ): ChangeListFacts {
        val token = user.accessToken
        val events = allReviewRequestedEvents(token, pr)
        val threads = allReviewThreads(token, pr)
        val fullThreads = threads.map {
            ChangeListFacts.Thread(
                startedBy = it.first.nodes?.firstOrNull()?.author?.login,
                comments = comments(token, it),
            )
        }
        return ChangeListFacts.fromPullRequestFields(
            user.login,
            pr,
            reviewRequested,
            events,
            fullThreads,
        )
    }

    private suspend fun allReviewRequestedEvents(
        token: String,
        pr: GitHubPullRequestFields,
    ): List<GitHubReviewRequestedEventFields> {
        val gone = { "Pull request ${pr.number} has gone" }
        return pr.reviewRequestedEvents.let { list ->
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
                        gone,
                    )
                Page(
                    more.nodes.orEmpty().mapNotNull {
                        it?.onReviewRequestedEvent?.gitHubReviewRequestedEventFields
                    },
                    more.pageInfo.run { startCursor.takeIf { hasPreviousPage } },
                )
            }
        }
    }

    private suspend fun allReviewThreads(
        token: String,
        pr: GitHubPullRequestFields,
    ): List<GitHubReviewThreadFields> {
        val gone = { "Pull request ${pr.number} has gone" }
        return pr.reviewThreads.let { list ->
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
                        gone,
                    )
                Page(
                    more.nodes.orEmpty().mapNotNull { it?.gitHubReviewThreadFields },
                    more.pageInfo.run { startCursor.takeIf { hasPreviousPage } },
                )
            }
        }
    }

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

    /**
     * The GitHub searches that find the user's CLs, run one after the other. They need search type
     * ISSUE_ADVANCED: the older ISSUE type returns nothing for OR queries (found in M0).
     */
    private enum class Search(val query: String) {
        REQUESTED("is:open is:pr user-review-requested:@me sort:updated-desc"),
        // Includes CLs that only a team the user is in is asked to review.
        OTHERS(
            "is:open is:pr (review-requested:@me OR reviewed-by:@me) -user-review-requested:@me" +
                " sort:updated-desc",
        );

        val next: Search?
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

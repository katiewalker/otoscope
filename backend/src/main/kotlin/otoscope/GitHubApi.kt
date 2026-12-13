package otoscope

import com.apollographql.apollo.ApolloClient
import com.apollographql.apollo.api.Optional
import com.apollographql.apollo.api.Query
import com.apollographql.apollo.exception.ApolloHttpException
import com.apollographql.ktor.http.KtorHttpEngine
import io.ktor.client.HttpClient
import otoscope.api.model.ChangeListRef
import otoscope.api.model.ChangeListSummary
import otoscope.api.model.GetChangeListResponse
import otoscope.api.model.Person
import otoscope.github.graphql.GetChangeListQuery
import otoscope.github.graphql.MoreRequestEventsQuery
import otoscope.github.graphql.MoreReviewRequestsQuery
import otoscope.github.graphql.MoreReviewThreadsQuery
import otoscope.github.graphql.MoreThreadCommentsQuery
import otoscope.github.graphql.SearchChangeListsQuery
import otoscope.github.graphql.fragment.ChangeListFields
import otoscope.github.graphql.fragment.ThreadCommentFields
import otoscope.github.graphql.fragment.ThreadFields
import otoscope.github.graphql.ViewerQuery

/**
 * GitHub's GraphQL API, called with a user's access token. Nothing is cached, so losing
 * access on GitHub takes effect on the next call. Throws [NotSignedIn] if GitHub rejects
 * the token, and [NotFound] if the user can't see what they asked for.
 *
 * ```
 * val github = GitHubApi(http)
 * val me: Person = github.viewer(accessToken).person
 * val waiting: List<ChangeListSummary> = github.listChangeLists(user)
 * val cl = github.getChangeList(user, ChangeListRef("acme", "widgets", 1))
 * ```
 */
class GitHubApi(http: HttpClient) {
    private val apollo = ApolloClient.Builder()
        .serverUrl("https://api.github.com/graphql")
        .httpEngine(KtorHttpEngine(http))
        .build()

    /** The token's owner: their GitHub user ID, and how to show them. */
    data class Viewer(val id: Long, val person: Person)

    suspend fun viewer(accessToken: String): Viewer {
        val viewer = query(accessToken, ViewerQuery()).viewer
        val id = checkNotNull(viewer.databaseId) { "GitHub didn't send ${viewer.login}'s ID" }.toLong()
        return Viewer(id, Person(username = viewer.login, name = viewer.name, avatarUrl = viewer.avatarUrl))
    }

    /**
     * ListChangeLists: one search for CLs the user is asked to review or has reviewed, read to the
     * last page. Fails rather than show part of the list if GitHub finds more than its search returns.
     */
    suspend fun listChangeLists(user: UserTokens): List<ChangeListSummary> {
        val facts = mutableListOf<ChangeListFacts>()
        var after: String? = null
        do {
            val search = query(user.accessToken, SearchChangeListsQuery(SEARCH, user.login, Optional.presentIfNotNull(after))).search
            check(search.issueCount <= SEARCH_LIMIT) {
                "GitHub found ${search.issueCount} CLs for ${user.login}, more than the $SEARCH_LIMIT its search returns"
            }
            for (pr in search.nodes.orEmpty().mapNotNull { it?.onPullRequest?.changeListFields }) facts += facts(user, pr)
            after = search.pageInfo.endCursor
        } while (search.pageInfo.hasNextPage)
        return waitingOnUser(facts, user.login)
    }

    /** GetChangeList (M1): summary and description only. */
    suspend fun getChangeList(user: UserTokens, ref: ChangeListRef): GetChangeListResponse {
        val pr = query(user.accessToken, GetChangeListQuery(ref.owner, ref.repo, ref.changeListNumber, user.login))
            .repository?.pullRequest ?: throw NotFound("No CL ${ref.owner}/${ref.repo}#${ref.changeListNumber}")
        return GetChangeListResponse(summary = summarize(facts(user, pr.changeListFields)), descriptionHtml = pr.bodyHTML)
    }

    /** The CL's facts, after fetching the rest of any list GitHub cut off at 100 items. */
    private suspend fun facts(user: UserTokens, pr: ChangeListFields): ChangeListFacts {
        val token = user.accessToken
        val gone = { "CL ${pr.number} has gone" }

        val requests = pr.reviewRequests.let { list ->
            allPages(list?.nodes.orEmpty().mapNotNull { it?.reviewRequestFields }, list?.pageInfo?.run { endCursor.takeIf { hasNextPage } }) { after ->
                val more = checkNotNull(query(token, MoreReviewRequestsQuery(pr.id, after)).node?.onPullRequest?.reviewRequests, gone)
                Page(more.nodes.orEmpty().mapNotNull { it?.reviewRequestFields }, more.pageInfo.run { endCursor.takeIf { hasNextPage } })
            }
        }
        val events = pr.requestEvents.let { list ->
            allPages(list.nodes.orEmpty().mapNotNull { it?.onReviewRequestedEvent?.requestEventFields }, list.pageInfo.run { startCursor.takeIf { hasPreviousPage } }) { before ->
                val more = checkNotNull(query(token, MoreRequestEventsQuery(pr.id, before)).node?.onPullRequest?.timelineItems, gone)
                Page(more.nodes.orEmpty().mapNotNull { it?.onReviewRequestedEvent?.requestEventFields }, more.pageInfo.run { startCursor.takeIf { hasPreviousPage } })
            }
        }
        val threads = pr.reviewThreads.let { list ->
            allPages(list.nodes.orEmpty().mapNotNull { it?.threadFields }, list.pageInfo.run { startCursor.takeIf { hasPreviousPage } }) { before ->
                val more = checkNotNull(query(token, MoreReviewThreadsQuery(pr.id, before)).node?.onPullRequest?.reviewThreads, gone)
                Page(more.nodes.orEmpty().mapNotNull { it?.threadFields }, more.pageInfo.run { startCursor.takeIf { hasPreviousPage } })
            }
        }
        val fullThreads = threads.map { ChangeListFacts.Thread(startedBy = it.first.nodes?.firstOrNull()?.author?.login, comments = comments(token, it)) }
        return pr.toFacts(user.login, requests, events, fullThreads)
    }

    private suspend fun comments(token: String, thread: ThreadFields): List<ThreadCommentFields> =
        thread.latest.let { list ->
            allPages(list.nodes.orEmpty().mapNotNull { it?.threadCommentFields }, list.pageInfo.run { startCursor.takeIf { hasPreviousPage } }) { before ->
                val more = checkNotNull(query(token, MoreThreadCommentsQuery(thread.id, before)).node?.onPullRequestReviewThread?.comments) { "Thread ${thread.id} has gone" }
                Page(more.nodes.orEmpty().mapNotNull { it?.threadCommentFields }, more.pageInfo.run { startCursor.takeIf { hasPreviousPage } })
            }
        }

    /** One page of a GitHub list, and the cursor for the rest if there is more. */
    private class Page<T>(val items: List<T>, val more: String?)

    /** [items] plus the rest of the list, fetched page by page from cursor [more]. */
    private suspend fun <T> allPages(items: List<T>, more: String?, fetch: suspend (cursor: String) -> Page<T>): List<T> {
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
        val response = apollo.query(query).addHttpHeader("Authorization", "Bearer $accessToken").execute()
        response.exception?.let { e ->
            if (e is ApolloHttpException && e.statusCode == 401) throw NotSignedIn("GitHub rejected the token")
            throw e
        }
        // A repo or CL the user can't see comes back as null data plus a NOT_FOUND error; callers turn the null into NotFound.
        // GitHub puts "type" at the top level of each error, which Apollo keeps in nonStandardFields.
        val errors = response.errors.orEmpty().filter { it.nonStandardFields?.get("type") != "NOT_FOUND" }
        if (errors.isNotEmpty()) error("GitHub GraphQL errors: ${errors.joinToString { it.message }}")
        return checkNotNull(response.data) { "GitHub GraphQL returned no data" }
    }

    private companion object {
        // ISSUE_ADVANCED is needed: the older ISSUE type returns nothing for this query (found in M0).
        const val SEARCH = "is:open is:pr (review-requested:@me OR reviewed-by:@me)"
        // GitHub search returns at most 1,000 results: https://docs.github.com/en/graphql/reference/search
        const val SEARCH_LIMIT = 1000
    }
}

/** Answered as 404: the CL doesn't exist, or the user can't see it. */
class NotFound(message: String) : Exception(message)

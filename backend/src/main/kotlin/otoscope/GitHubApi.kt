package otoscope

import com.apollographql.apollo.ApolloClient
import com.apollographql.apollo.api.Optional
import com.apollographql.apollo.api.Query
import com.apollographql.apollo.exception.ApolloHttpException
import otoscope.api.model.ChangeListRef
import otoscope.api.model.ChangeListSummary
import otoscope.api.model.GetChangeListResponse
import otoscope.api.model.Person
import otoscope.github.graphql.GetChangeListQuery
import otoscope.github.graphql.SearchChangeListsQuery
import otoscope.github.graphql.ViewerQuery

class NotFound(message: String) : Exception(message)

/** GitHub's GraphQL API, called as the signed-in user. Nothing is cached. */
class GitHubApi(private val auth: GitHubAuth) {
    private val apollo = ApolloClient.Builder().serverUrl("https://api.github.com/graphql").build()

    private suspend fun <D : Query.Data> query(userId: Long, q: Query<D>): D {
        val token = auth.accessToken(userId).accessToken
        val response = apollo.query(q).addHttpHeader("Authorization", "Bearer $token").execute()
        response.exception?.let { e ->
            if (e is ApolloHttpException && e.statusCode == 401) {
                auth.forget(userId)
                throw NotSignedIn("GitHub rejected the token")
            }
            throw e
        }
        val data = response.data
        if (data == null || (response.errors?.isNotEmpty() == true && response.errors!!.any { it.extensions?.get("type") != "NOT_FOUND" })) {
            throw IllegalStateException("GitHub GraphQL errors: ${response.errors?.joinToString { it.message }}")
        }
        return data
    }

    suspend fun viewer(userId: Long): Person {
        val v = query(userId, ViewerQuery()).viewer
        return Person(username = v.login, name = v.name, avatarUrl = v.avatarUrl)
    }

    /** ListChangeLists: one search for CLs the user is asked to review or has reviewed. */
    suspend fun listChangeLists(userId: Long): List<ChangeListSummary> {
        val login = auth.accessToken(userId).login
        val facts = mutableListOf<ChangeListFacts>()
        var after: String? = null
        repeat(MAX_PAGES) {
            val search = query(userId, SearchChangeListsQuery(SEARCH, login, Optional.presentIfNotNull(after))).search
            search.nodes.orEmpty().mapNotNullTo(facts) { it?.onPullRequest?.changeListFields?.toFacts(login) }
            if (!search.pageInfo.hasNextPage) return waitingOnUser(facts, login)
            after = search.pageInfo.endCursor
        }
        return waitingOnUser(facts, login)
    }

    /** GetChangeList (M1): summary and description only. */
    suspend fun getChangeList(userId: Long, ref: ChangeListRef): GetChangeListResponse {
        val login = auth.accessToken(userId).login
        val pr = query(userId, GetChangeListQuery(ref.owner, ref.repo, ref.changeListNumber, login))
            .repository?.pullRequest ?: throw NotFound("No CL ${ref.owner}/${ref.repo}#${ref.changeListNumber}")
        return GetChangeListResponse(summary = summarize(pr.changeListFields.toFacts(login)), descriptionHtml = pr.bodyHTML)
    }

    private companion object {
        const val SEARCH = "is:open is:pr (review-requested:@me OR reviewed-by:@me)"
        const val MAX_PAGES = 8
    }
}

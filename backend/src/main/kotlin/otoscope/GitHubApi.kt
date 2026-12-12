package otoscope

import com.apollographql.apollo.ApolloClient
import com.apollographql.apollo.api.Optional
import com.apollographql.apollo.api.Query
import com.apollographql.apollo.exception.ApolloHttpException
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import otoscope.api.model.ChangeListRef
import otoscope.api.model.ChangeListSummary
import otoscope.api.model.GetChangeListResponse
import otoscope.api.model.Person
import otoscope.github.graphql.GetChangeListQuery
import otoscope.github.graphql.SearchChangeListsQuery

/** The CL doesn't exist, or the user can't see it. */
class NotFound(message: String) : Exception(message)

/**
 * GitHub's API, called as the signed-in user. Nothing is cached, so losing access
 * on GitHub takes effect on the next call.
 *
 * ```
 * val me: Person = github.viewer(userId)
 * val waiting: List<ChangeListSummary> = github.listChangeLists(userId)
 * val cl = github.getChangeList(userId, ChangeListRef("katiewalker", "otoscope", 1))
 * ```
 */
class GitHubApi(private val auth: GitHubAuth, private val http: HttpClient) {
    private val apollo = ApolloClient.Builder().serverUrl("https://api.github.com/graphql").build()

    @Serializable
    private data class User(val login: String, val name: String? = null, @SerialName("avatar_url") val avatarUrl: String)

    suspend fun viewer(userId: Long): Person {
        val user: User = rest(userId, "/user").body()
        return Person(username = user.login, name = user.name, avatarUrl = user.avatarUrl)
    }

    /** ListChangeLists: one search for CLs the user is asked to review or has reviewed. */
    suspend fun listChangeLists(userId: Long): List<ChangeListSummary> {
        val login = auth.accessToken(userId).login
        val facts = mutableListOf<ChangeListFacts>()
        var after: String? = null
        repeat(MAX_PAGES) {
            val search = graphql(userId, SearchChangeListsQuery(SEARCH, login, Optional.presentIfNotNull(after))).search
            search.nodes.orEmpty().mapNotNullTo(facts) { it?.onPullRequest?.changeListFields?.toFacts(login) }
            if (!search.pageInfo.hasNextPage) return waitingOnUser(facts, login)
            after = search.pageInfo.endCursor
        }
        return waitingOnUser(facts, login)
    }

    /** GetChangeList (M1): summary and description only. Throws NotFound if the user can't see the CL. */
    suspend fun getChangeList(userId: Long, ref: ChangeListRef): GetChangeListResponse {
        val login = auth.accessToken(userId).login
        val pr = graphql(userId, GetChangeListQuery(ref.owner, ref.repo, ref.changeListNumber, login))
            .repository?.pullRequest ?: throw NotFound("No CL ${ref.owner}/${ref.repo}#${ref.changeListNumber}")
        return GetChangeListResponse(summary = summarize(pr.changeListFields.toFacts(login)), descriptionHtml = pr.bodyHTML)
    }

    private suspend fun <D : Query.Data> graphql(userId: Long, q: Query<D>): D {
        val token = auth.accessToken(userId).accessToken
        val response = apollo.query(q).addHttpHeader("Authorization", "Bearer $token").execute()
        response.exception?.let { e ->
            if (e is ApolloHttpException && e.statusCode == 401) {
                auth.forget(userId)
                throw NotSignedIn("GitHub rejected the token")
            }
            throw e
        }
        // A repo or CL the user can't see comes back as null data plus a NOT_FOUND error; callers turn the null into NotFound.
        val errors = response.errors.orEmpty().filter { it.extensions?.get("type") != "NOT_FOUND" }
        if (errors.isNotEmpty()) error("GitHub GraphQL errors: ${errors.joinToString { it.message }}")
        return checkNotNull(response.data) { "GitHub GraphQL returned no data" }
    }

    private suspend fun rest(userId: Long, path: String): HttpResponse {
        val token = auth.accessToken(userId).accessToken
        val response = http.get("https://api.github.com$path") {
            bearerAuth(token)
            header("Accept", "application/vnd.github+json")
        }
        // GitHub no longer accepts the token: the user revoked otoscope, or it was reset.
        if (response.status == HttpStatusCode.Unauthorized) {
            auth.forget(userId)
            throw NotSignedIn("GitHub rejected the token")
        }
        check(response.status.isSuccess()) { "GitHub answered ${response.status} for $path" }
        return response
    }

    private companion object {
        // ISSUE_ADVANCED is needed: the older ISSUE type returns nothing for this query (found in M0).
        const val SEARCH = "is:open is:pr (review-requested:@me OR reviewed-by:@me)"
        // 25 per page; a reviewer with more than 200 open CLs sees the 200 most recently matched.
        const val MAX_PAGES = 8
    }
}

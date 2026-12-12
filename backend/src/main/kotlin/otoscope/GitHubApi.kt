package otoscope

import com.apollographql.apollo.ApolloClient
import com.apollographql.apollo.api.Query
import com.apollographql.apollo.exception.ApolloHttpException
import com.apollographql.ktor.http.KtorHttpEngine
import io.ktor.client.HttpClient
import otoscope.api.model.Person
import otoscope.github.graphql.ViewerQuery

/**
 * GitHub's GraphQL API, with requests sent through [http].
 *
 * ```
 * val graphql = gitHubGraphQL(http)
 * val viewer = graphql.queryAs(token, ViewerQuery()).viewer
 * ```
 */
fun gitHubGraphQL(http: HttpClient): ApolloClient =
    ApolloClient.Builder().serverUrl("https://api.github.com/graphql").httpEngine(KtorHttpEngine(http)).build()

/** Runs [query] as the owner of [token]. Throws [NotSignedIn] if GitHub rejects the token. */
suspend fun <D : Query.Data> ApolloClient.queryAs(token: String, query: Query<D>): D {
    val response = query(query).addHttpHeader("Authorization", "Bearer $token").execute()
    response.exception?.let { e ->
        if (e is ApolloHttpException && e.statusCode == 401) throw NotSignedIn("GitHub rejected the token")
        throw e
    }
    if (!response.errors.isNullOrEmpty()) error("GitHub GraphQL errors: ${response.errors!!.joinToString { it.message }}")
    return checkNotNull(response.data) { "GitHub GraphQL returned no data" }
}

/**
 * GitHub's API, called as the signed-in user. Nothing is cached, so losing access
 * on GitHub takes effect on the next call.
 *
 * ```
 * val me: Person = github.viewer(userId)
 * ```
 */
class GitHubApi(private val auth: GitHubAuth, private val graphql: ApolloClient) {
    suspend fun viewer(userId: Long): Person {
        val viewer = query(userId, ViewerQuery()).viewer
        return Person(username = viewer.login, name = viewer.name, avatarUrl = viewer.avatarUrl)
    }

    private suspend fun <D : Query.Data> query(userId: Long, query: Query<D>): D =
        try {
            graphql.queryAs(auth.accessToken(userId).accessToken, query)
        } catch (e: NotSignedIn) {
            // GitHub no longer accepts the token: the user revoked otoscope, or it was reset.
            auth.forget(userId)
            throw e
        }
}

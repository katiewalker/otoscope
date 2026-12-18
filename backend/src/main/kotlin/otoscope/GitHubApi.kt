package otoscope

import com.apollographql.apollo.ApolloClient
import com.apollographql.apollo.api.Query
import com.apollographql.apollo.exception.ApolloHttpException
import com.apollographql.ktor.http.KtorHttpEngine
import io.ktor.client.HttpClient
import io.ktor.http.HttpStatusCode
import otoscope.api.model.Person
import otoscope.github.graphql.ViewerQuery

/**
 * GitHub's GraphQL API, called with a user's access token. Nothing is cached, so losing access on
 * GitHub takes effect on the next call. Throws [NotSignedIn] if GitHub rejects the token.
 *
 * ```
 * val github = GitHubApi(http)
 * val me: Person = github.viewer(accessToken).person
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
        val viewer = query(accessToken, ViewerQuery()).viewer
        val id =
            checkNotNull(viewer.databaseId) { "GitHub didn't send ${viewer.login}'s ID" }.toLong()
        return Viewer(
            id,
            Person(username = viewer.login, name = viewer.name, avatarUrl = viewer.avatarUrl),
        )
    }

    private suspend fun <D : Query.Data> query(accessToken: String, query: Query<D>): D {
        val response =
            apollo.query(query).addHttpHeader("Authorization", "Bearer $accessToken").execute()
        response.exception?.let { e ->
            if (e is ApolloHttpException && e.statusCode == HttpStatusCode.Unauthorized.value)
                throw NotSignedIn("GitHub rejected the token")
            throw e
        }
        response.errors
            ?.takeIf { it.isNotEmpty() }
            ?.let { errors ->
                error("GitHub GraphQL errors: ${errors.joinToString { it.message }}")
            }
        return checkNotNull(response.data) { "GitHub GraphQL returned no data" }
    }
}

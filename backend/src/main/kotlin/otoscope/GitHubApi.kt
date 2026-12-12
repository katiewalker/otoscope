package otoscope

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
import otoscope.api.model.Person

/**
 * GitHub's API, called as the signed-in user. Nothing is cached, so losing access
 * on GitHub takes effect on the next call.
 *
 * ```
 * val me: Person = github.viewer(userId)
 * ```
 */
class GitHubApi(private val auth: GitHubAuth, private val http: HttpClient) {
    @Serializable
    private data class User(val login: String, val name: String? = null, @SerialName("avatar_url") val avatarUrl: String)

    suspend fun viewer(userId: Long): Person {
        val user: User = rest(userId, "/user").body()
        return Person(username = user.login, name = user.name, avatarUrl = user.avatarUrl)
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
}

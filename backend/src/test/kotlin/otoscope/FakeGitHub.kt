package otoscope

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json

/**
 * A fake GitHub that answers sign-in, token refresh, the viewer query and the pull request search
 * with what the test sets. Pass [http] to the code under test.
 *
 * ```
 * val github = FakeGitHub()
 * github.user = FakeGitHub.User(id = 42, login = "rin-reviewer", name = "Rin Reviewer", avatarUrl = "https://avatars.example/rin.png")
 * github.signInTokens = FakeGitHub.Tokens(access = "ghu_rin", refresh = "ghr_rin")
 * ```
 */
class FakeGitHub {
    /** Who signs in, and who the viewer query returns. */
    var user =
        User(
            id = 1,
            login = "someone",
            name = "Someone",
            avatarUrl = "https://avatars.example/someone.png",
        )

    /** The tokens GitHub gives for a sign-in code. */
    var signInTokens = Tokens(access = "ghu_from_sign_in", refresh = "ghr_from_sign_in")

    /** The tokens GitHub gives for a refresh token, or null to reject it as bad_refresh_token. */
    var refreshTokens: Tokens? = Tokens(access = "ghu_from_refresh", refresh = "ghr_from_refresh")

    /** What the pull request search answers, built with [GitHubJson.searchPage]. */
    var searchPage = GitHubJson.searchPage(found = 0, hasNextPage = false, endCursor = null)

    /**
     * What a request for one pull request answers. By default, GitHub's answer for a repo that
     * doesn't exist or that the user can't see.
     */
    var pullRequestAnswer =
        """{"data":{"repository":null},"errors":[{"type":"NOT_FOUND","path":["repository"],"message":"Could not resolve to a Repository."}]}"""

    /**
     * What each request for review threads, or for more comments of one, answers, in order. Build
     * them with [GitHubJson.reviewThreadPage] and [GitHubJson.reviewCommentPage].
     */
    val reviewThreadAnswers = ArrayDeque<String>()

    /**
     * What a request for a repo answers. By default, GitHub's answer for a repo the user can't see.
     */
    var repositoryAnswer =
        """{"data":{"repository":null},"errors":[{"type":"NOT_FOUND","path":["repository"],"message":"Could not resolve to a Repository."}]}"""

    /**
     * What a request for a pull request's base branch answers. By default, GitHub's answer for a
     * repo that doesn't exist or that the user can't see.
     */
    var baseBranchAnswer = repositoryAnswer

    /** The GraphQL requests otoscope sent, as JSON. */
    val graphqlRequests = mutableListOf<String>()

    /** How many times otoscope asked to refresh. */
    var refreshes = 0
        private set

    val http =
        HttpClient(MockEngine { answer(it) }) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }

    data class User(val id: Long, val login: String, val name: String, val avatarUrl: String)

    /** Lifetimes are in seconds; GitHub's are 8 hours and about 6 months. */
    data class Tokens(
        val access: String,
        val refresh: String,
        val accessLifetime: Long = 28800,
        val refreshLifetime: Long = 15724800,
    )

    private suspend fun MockRequestHandleScope.answer(req: HttpRequestData) =
        when (req.url.encodedPath) {
            "/login/oauth/access_token" ->
                if ("grant_type=refresh_token" in req.body.toByteArray().decodeToString()) {
                    refreshes++
                    delay(50) // Long enough for parallel callers to pile up behind a refresh.
                    respond(
                        refreshTokens?.json() ?: """{"error":"bad_refresh_token"}""",
                        headers = JSON,
                    )
                } else {
                    respond(signInTokens.json(), headers = JSON)
                }
            "/graphql" -> {
                val request = req.body.toByteArray().decodeToString()
                graphqlRequests += request
                val answer =
                    if ("GetGitHubBaseBranch" in request) baseBranchAnswer
                    else if ("SearchGitHubPullRequests" in request) searchPage
                    else if ("GetGitHubPullRequest" in request) pullRequestAnswer
                    else if ("GetGitHubReviewThreads" in request) reviewThreadAnswers.removeFirst()
                    else if ("GetGitHubLaterReviewComments" in request)
                        reviewThreadAnswers.removeFirst()
                    else if ("GetGitHubRepository" in request) repositoryAnswer
                    else
                        """{"data":{"viewer":{"databaseId":${user.id},"login":"${user.login}","name":"${user.name}","avatarUrl":"${user.avatarUrl}"}}}"""
                respond(answer, headers = JSON)
            }
            else -> respond("", HttpStatusCode.NotFound)
        }

    private fun Tokens.json() =
        """{"access_token":"$access","expires_in":$accessLifetime,"refresh_token":"$refresh","refresh_token_expires_in":$refreshLifetime}"""

    private companion object {
        val JSON = headersOf(HttpHeaders.ContentType, "application/json")
    }
}

package otoscope

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.runBlocking
import otoscope.api.model.Person

class GitHubApiTest {
    @Test
    fun `Send the user's token to GitHub, and return who GitHub says they are`() =
        runBlocking<Unit> {
            answer =
                """{"data":{"viewer":{"databaseId":42,"login":"rin-reviewer","name":"Rin Reviewer","avatarUrl":"https://avatars.example/rin.png"}}}"""

            val viewer = github.viewer(accessToken = "ghu_rin")

            assertEquals("Bearer ghu_rin", authorization)
            assertEquals(
                GitHubApi.Viewer(
                    42,
                    Person(
                        username = "rin-reviewer",
                        name = "Rin Reviewer",
                        avatarUrl = "https://avatars.example/rin.png",
                    ),
                ),
                viewer,
            )
        }

    @Test
    fun `Throw NotSignedIn when GitHub rejects the token`() {
        status = HttpStatusCode.Unauthorized
        answer = """{"message":"Bad credentials"}"""

        val error = runCatching { runBlocking { github.viewer("ghu_revoked") } }.exceptionOrNull()

        assertIs<NotSignedIn>(error)
    }

    @Test
    fun `Fail the call when GitHub answers with GraphQL errors`() {
        answer = """{"data":null,"errors":[{"message":"Something went wrong"}]}"""

        val e = runCatching { runBlocking { github.viewer("ghu_rin") } }.exceptionOrNull()

        assertIs<IllegalStateException>(e)
        assertEquals("GitHub GraphQL errors: Something went wrong", e.message)
    }

    // A fake GitHub GraphQL endpoint: tests set its answer.

    private var status = HttpStatusCode.OK
    private var answer = ""
    private var authorization: String? = null

    private val github =
        GitHubApi(
            HttpClient(
                MockEngine { req ->
                    authorization = req.headers[HttpHeaders.Authorization]
                    respond(answer, status, headersOf(HttpHeaders.ContentType, "application/json"))
                },
            ),
        )
}

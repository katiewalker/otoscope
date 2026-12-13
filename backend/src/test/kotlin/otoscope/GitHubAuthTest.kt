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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class GitHubAuthTest {
    @Test fun `signing in saves the tokens with their expiry times`() = runBlocking<Unit> {
        val signIn = auth.completeSignIn("code")
        assertEquals(42, signIn.userId)
        val saved = assertNotNull(store.user(42))
        assertEquals("ghu_first", saved.accessToken)
        assertEquals(START + 28800, saved.accessExpiresAt)
        assertEquals(START + 15724800, saved.refreshExpiresAt)
    }

    @Test fun `signing in on a second browser keeps the first one signed in`() = runBlocking<Unit> {
        val first = auth.completeSignIn("code")
        val second = auth.completeSignIn("code")
        assertEquals(first, second)
        assertEquals("rin-reviewer", auth.asUser(first) { it.login })
    }

    @Test fun `uses the saved token while it has more than 5 minutes left`() = runBlocking<Unit> {
        val signIn = auth.completeSignIn("code")
        clock += 28800 - 301
        assertEquals("ghu_first", auth.asUser(signIn) { it.accessToken })
        assertEquals(0, refreshes)
    }

    @Test fun `refreshes the token when it has 5 minutes or less left`() = runBlocking<Unit> {
        val signIn = auth.completeSignIn("code")
        clock += 28800 - 300
        assertEquals("ghu_refreshed", auth.asUser(signIn) { it.accessToken })
        assertEquals("ghu_refreshed", store.user(42)?.accessToken)
        assertEquals(1, refreshes)
    }

    @Test fun `parallel calls refresh only once, since each refresh token works once`() = runBlocking<Unit> {
        val signIn = auth.completeSignIn("code")
        clock += 28800
        val tokens = List(5) { async { auth.asUser(signIn) { it.accessToken } } }.awaitAll()
        assertEquals(List(5) { "ghu_refreshed" }, tokens)
        assertEquals(1, refreshes)
    }

    @Test fun `a refresh token GitHub rejects signs the user out`() = runBlocking<Unit> {
        val signIn = auth.completeSignIn("code")
        clock += 28800
        refreshAnswer = """{"error":"bad_refresh_token"}"""
        assertFailsWith<NotSignedIn> { auth.asUser(signIn) { it.accessToken } }
        assertNull(store.user(42))
    }

    @Test fun `an expired refresh token signs the user out without asking GitHub`() = runBlocking<Unit> {
        val signIn = auth.completeSignIn("code")
        clock += 15724800
        assertFailsWith<NotSignedIn> { auth.asUser(signIn) { it.accessToken } }
        assertNull(store.user(42))
        assertEquals(0, refreshes)
    }

    @Test fun `GitHub rejecting the token signs the user out`() = runBlocking<Unit> {
        val signIn = auth.completeSignIn("code")
        assertFailsWith<NotSignedIn> { auth.asUser(signIn) { throw NotSignedIn("GitHub rejected the token") } }
        assertNull(store.user(42))
    }

    @Test fun `a cookie with an old sign-in ID isn't signed in, and doesn't sign anyone out`() = runBlocking<Unit> {
        val signIn = auth.completeSignIn("code")
        val old = signIn.copy(signInId = "from-before-signing-out")
        assertFailsWith<NotSignedIn> { auth.asUser(old) { it.accessToken } }
        auth.signOut(old)
        assertNotNull(store.user(42))
        assertEquals(emptyList(), revoked)
    }

    @Test fun `signing out revokes the token on GitHub and deletes it here`() = runBlocking<Unit> {
        val signIn = auth.completeSignIn("code")
        auth.signOut(signIn)
        assertEquals(listOf("""{"access_token":"ghu_first"}"""), revoked)
        assertNull(store.user(42))
        assertFailsWith<NotSignedIn> { auth.asUser(signIn) { it.accessToken } }
    }

    @Test fun `signing out still deletes the tokens if GitHub can't be reached`() = runBlocking<Unit> {
        val signIn = auth.completeSignIn("code")
        revokeFails = true
        auth.signOut(signIn)
        assertNull(store.user(42))
    }

    // A fake GitHub with a clock the tests move forward.

    private var clock = START
    private var refreshes = 0
    private var refreshAnswer = """{"access_token":"ghu_refreshed","expires_in":28800,"refresh_token":"ghr_refreshed","refresh_token_expires_in":15724800}"""
    private var revokeFails = false
    private val revoked = mutableListOf<String>()

    private val http = HttpClient(MockEngine { req -> fakeGitHub(req) }) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
    }
    private val store = TokenStore(Files.createTempDirectory("tokens").resolve("tokens.enc"), ByteArray(32) { 2 })
    private val auth = GitHubAuth(config(), store, http, GitHubApi(http), now = { clock })

    private suspend fun MockRequestHandleScope.fakeGitHub(req: HttpRequestData) =
        when (req.url.encodedPath) {
            "/login/oauth/access_token" -> {
                val form = req.body.toByteArray().decodeToString()
                if ("grant_type=refresh_token" in form) {
                    refreshes++
                    delay(50) // Long enough for parallel callers to pile up behind the refresh.
                    respond(refreshAnswer, headers = JSON)
                } else {
                    respond("""{"access_token":"ghu_first","expires_in":28800,"refresh_token":"ghr_first","refresh_token_expires_in":15724800}""", headers = JSON)
                }
            }
            "/graphql" -> respond(
                """{"data":{"viewer":{"databaseId":42,"login":"rin-reviewer","name":"Rin Reviewer","avatarUrl":"https://avatars.example/rin.png"}}}""",
                headers = JSON,
            )
            "/applications/Iv23test/token" ->
                if (revokeFails) {
                    error("GitHub can't be reached")
                } else {
                    revoked += req.body.toByteArray().decodeToString()
                    respond("", HttpStatusCode.NoContent)
                }
            else -> respond("", HttpStatusCode.NotFound)
        }

    private fun config() = Config(
        publicUrl = "http://localhost",
        port = 0,
        dataDir = Files.createTempDirectory("otoscope"),
        webDir = null,
        githubClientId = "Iv23test",
        githubClientSecret = "client-secret",
        webhookSecret = "hook-secret",
        sessionKey = ByteArray(32) { 1 },
        tokenKey = ByteArray(32) { 2 },
    )

    private companion object {
        const val START = 1_000_000L
        val JSON = headersOf(HttpHeaders.ContentType, "application/json")
    }
}

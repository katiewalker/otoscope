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
    @Test fun `Save the tokens from sign-in, with when each one expires`() = runBlocking<Unit> {
        val signIn = auth.completeSignIn("code")
        assertEquals(RIN_ID, signIn.userId)
        val saved = assertNotNull(store.user(RIN_ID))
        assertEquals(ACCESS_TOKEN_FROM_SIGN_IN, saved.accessToken)
        assertEquals(START + ACCESS_LIFETIME, saved.accessExpiresAt)
        assertEquals(START + REFRESH_LIFETIME, saved.refreshExpiresAt)
    }

    @Test fun `Keep the first browser signed in when the user signs in on a second one`() = runBlocking<Unit> {
        val first = auth.completeSignIn("code")
        val second = auth.completeSignIn("code")
        assertEquals(first, second)
        assertEquals("rin-reviewer", auth.asUser(first) { it.login })
    }

    @Test fun `Use the saved access token while it has more than 5 minutes left`() = runBlocking<Unit> {
        val signIn = auth.completeSignIn("code")
        clock += ACCESS_LIFETIME - 301
        assertEquals(ACCESS_TOKEN_FROM_SIGN_IN, auth.asUser(signIn) { it.accessToken })
        assertEquals(0, refreshes)
    }

    @Test fun `Refresh the access token when it has 5 minutes or less left`() = runBlocking<Unit> {
        val signIn = auth.completeSignIn("code")
        clock += ACCESS_LIFETIME - 300
        assertEquals(ACCESS_TOKEN_FROM_REFRESH, auth.asUser(signIn) { it.accessToken })
        assertEquals(ACCESS_TOKEN_FROM_REFRESH, store.user(RIN_ID)?.accessToken)
        assertEquals(1, refreshes)
    }

    @Test fun `Refresh only once for parallel calls, because GitHub accepts each refresh token once`() = runBlocking<Unit> {
        val signIn = auth.completeSignIn("code")
        clock += ACCESS_LIFETIME
        val tokens = List(5) { async { auth.asUser(signIn) { it.accessToken } } }.awaitAll()
        assertEquals(List(5) { ACCESS_TOKEN_FROM_REFRESH }, tokens)
        assertEquals(1, refreshes)
    }

    @Test fun `Sign the user out when GitHub rejects the refresh token`() = runBlocking<Unit> {
        val signIn = auth.completeSignIn("code")
        clock += ACCESS_LIFETIME
        refreshAnswer = """{"error":"bad_refresh_token"}"""
        assertFailsWith<NotSignedIn> { auth.asUser(signIn) { it.accessToken } }
        assertNull(store.user(RIN_ID))
    }

    @Test fun `Sign the user out when the refresh token has expired, without asking GitHub`() = runBlocking<Unit> {
        val signIn = auth.completeSignIn("code")
        clock += REFRESH_LIFETIME
        assertFailsWith<NotSignedIn> { auth.asUser(signIn) { it.accessToken } }
        assertNull(store.user(RIN_ID))
        assertEquals(0, refreshes)
    }

    @Test fun `Sign the user out when GitHub rejects the access token`() = runBlocking<Unit> {
        val signIn = auth.completeSignIn("code")
        // GitHubApi throws NotSignedIn when GitHub answers 401.
        assertFailsWith<NotSignedIn> { auth.asUser(signIn) { throw NotSignedIn("GitHub rejected the token") } }
        assertNull(store.user(RIN_ID))
    }

    @Test fun `Reject a cookie from an earlier sign-in, and don't let it sign the user out`() = runBlocking<Unit> {
        val signIn = auth.completeSignIn("code")
        val earlier = signIn.copy(signInId = "from-before-the-user-last-signed-out")
        assertFailsWith<NotSignedIn> { auth.asUser(earlier) { it.accessToken } }
        auth.signOut(earlier)
        assertNotNull(store.user(RIN_ID))
    }

    @Test fun `Delete the user's tokens when they sign out`() = runBlocking<Unit> {
        val signIn = auth.completeSignIn("code")
        auth.signOut(signIn)
        assertNull(store.user(RIN_ID))
        assertFailsWith<NotSignedIn> { auth.asUser(signIn) { it.accessToken } }
    }

    // A fake GitHub where Rin Reviewer signs in, with a clock the tests move forward.

    private var clock = START
    private var refreshes = 0
    private var refreshAnswer = tokenAnswer(ACCESS_TOKEN_FROM_REFRESH, "ghr_from_refresh")

    private val http = HttpClient(MockEngine { req -> fakeGitHub(req) }) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
    }
    private val store = TokenStore(Files.createTempDirectory("tokens").resolve("tokens.enc"), ByteArray(32) { 2 })
    private val auth = GitHubAuth(config(), store, http, GitHubApi(http), now = { clock })

    private suspend fun MockRequestHandleScope.fakeGitHub(req: HttpRequestData) = when (req.url.encodedPath) {
        "/login/oauth/access_token" ->
            if ("grant_type=refresh_token" in req.body.toByteArray().decodeToString()) {
                refreshes++
                delay(50) // Long enough for parallel callers to pile up behind the refresh.
                respond(refreshAnswer, headers = JSON)
            } else {
                respond(tokenAnswer(ACCESS_TOKEN_FROM_SIGN_IN, "ghr_from_sign_in"), headers = JSON)
            }
        "/graphql" -> respond(
            """{"data":{"viewer":{"databaseId":$RIN_ID,"login":"rin-reviewer","name":"Rin Reviewer","avatarUrl":"https://avatars.example/rin.png"}}}""",
            headers = JSON,
        )
        else -> respond("", HttpStatusCode.NotFound)
    }

    private fun tokenAnswer(accessToken: String, refreshToken: String) =
        """{"access_token":"$accessToken","expires_in":$ACCESS_LIFETIME,"refresh_token":"$refreshToken","refresh_token_expires_in":$REFRESH_LIFETIME}"""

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
        const val RIN_ID = 42L
        const val ACCESS_TOKEN_FROM_SIGN_IN = "ghu_from_sign_in"
        const val ACCESS_TOKEN_FROM_REFRESH = "ghu_from_refresh"
        // The lifetimes GitHub gives user tokens: 8 hours, and about 6 months.
        const val ACCESS_LIFETIME = 28800L
        const val REFRESH_LIFETIME = 15724800L
        const val START = 1_000_000L
        val JSON = headersOf(HttpHeaders.ContentType, "application/json")
    }
}

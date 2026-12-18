package otoscope

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking

class GitHubAuthTest {
    @Test
    fun `Save the tokens from sign-in, with when each one expires`() =
        runBlocking<Unit> {
            github.user = github.user.copy(id = 42)
            github.signInTokens =
                FakeGitHub.Tokens(
                    access = "ghu_rin",
                    refresh = "ghr_rin",
                    accessLifetime = 3600,
                    refreshLifetime = 7200,
                )
            clock = 1000

            val signIn = auth.completeSignIn("code")

            assertEquals(SignIn(userId = 42), signIn)
            val saved = assertNotNull(store.user(42))
            assertEquals("ghu_rin", saved.accessToken)
            assertEquals("ghr_rin", saved.refreshToken)
            assertEquals(1000 + 3600, saved.accessExpiresAt)
            assertEquals(1000 + 7200, saved.refreshExpiresAt)
        }

    @Test
    fun `Use the saved access token while it has more than 5 minutes left`() =
        runBlocking<Unit> {
            github.signInTokens =
                FakeGitHub.Tokens(
                    access = "ghu_from_sign_in",
                    refresh = "ghr_from_sign_in",
                    accessLifetime = 3600,
                )
            val signIn = auth.completeSignIn("code")
            clock = 3600 - 301

            val token = auth.asUser(signIn) { it.accessToken }

            assertEquals("ghu_from_sign_in", token)
            assertEquals(0, github.refreshes)
        }

    @Test
    fun `Refresh the access token when it has 5 minutes or less left`() =
        runBlocking<Unit> {
            github.signInTokens =
                FakeGitHub.Tokens(
                    access = "ghu_from_sign_in",
                    refresh = "ghr_from_sign_in",
                    accessLifetime = 3600,
                )
            github.refreshTokens =
                FakeGitHub.Tokens(access = "ghu_from_refresh", refresh = "ghr_from_refresh")
            val signIn = auth.completeSignIn("code")
            clock = 3600 - 300

            val token = auth.asUser(signIn) { it.accessToken }

            assertEquals("ghu_from_refresh", token)
            assertEquals("ghu_from_refresh", store.user(signIn.userId)?.accessToken)
            assertEquals(1, github.refreshes)
        }

    @Test
    fun `Refresh only once for parallel calls, because GitHub accepts each refresh token once`() =
        runBlocking<Unit> {
            github.signInTokens =
                FakeGitHub.Tokens(
                    access = "ghu_from_sign_in",
                    refresh = "ghr_from_sign_in",
                    accessLifetime = 3600,
                )
            github.refreshTokens =
                FakeGitHub.Tokens(access = "ghu_from_refresh", refresh = "ghr_from_refresh")
            val signIn = auth.completeSignIn("code")
            clock = 3600

            val tokens = List(5) { async { auth.asUser(signIn) { it.accessToken } } }.awaitAll()

            assertEquals(List(5) { "ghu_from_refresh" }, tokens)
            assertEquals(1, github.refreshes)
        }

    @Test
    fun `Sign the user out when GitHub rejects the refresh token`() =
        runBlocking<Unit> {
            github.signInTokens =
                FakeGitHub.Tokens(
                    access = "ghu_from_sign_in",
                    refresh = "ghr_from_sign_in",
                    accessLifetime = 3600,
                )
            github.refreshTokens = null
            val signIn = auth.completeSignIn("code")
            clock = 3600

            val error = runCatching { auth.asUser(signIn) { it.accessToken } }.exceptionOrNull()

            assertIs<NotSignedIn>(error)
            assertNull(store.user(signIn.userId))
        }

    @Test
    fun `Sign the user out when the refresh token has expired, without asking GitHub`() =
        runBlocking<Unit> {
            github.signInTokens =
                FakeGitHub.Tokens(
                    access = "ghu_from_sign_in",
                    refresh = "ghr_from_sign_in",
                    accessLifetime = 3600,
                    refreshLifetime = 7200,
                )
            val signIn = auth.completeSignIn("code")
            clock = 7200

            val error = runCatching { auth.asUser(signIn) { it.accessToken } }.exceptionOrNull()

            assertIs<NotSignedIn>(error)
            assertNull(store.user(signIn.userId))
            assertEquals(0, github.refreshes)
        }

    @Test
    fun `Sign the user out when GitHub rejects the access token`() =
        runBlocking<Unit> {
            val signIn = auth.completeSignIn("code")
            val gitHubRejectsTheToken: suspend (UserTokens) -> Unit = {
                throw NotSignedIn("GitHub rejected the token")
            } // As GitHubApi does on a 401.

            val error = runCatching { auth.asUser(signIn, gitHubRejectsTheToken) }.exceptionOrNull()

            assertIs<NotSignedIn>(error)
            assertNull(store.user(signIn.userId))
        }

    @Test
    fun `Throw NotSignedIn for a user otoscope has no tokens for`() =
        runBlocking<Unit> {
            val nobody = SignIn(userId = 42)

            val error = runCatching { auth.asUser(nobody) { it.accessToken } }.exceptionOrNull()

            assertIs<NotSignedIn>(error)
        }

    // Tests set up what this fake GitHub answers, and move the clock, which starts at 0.
    private val github = FakeGitHub()
    private var clock = 0L
    private val store =
        TokenStore(Files.createTempDirectory("tokens").resolve("tokens.enc"), ByteArray(32) { 2 })
    private val auth =
        GitHubAuth(config(), store, github.http, GitHubApi(github.http), now = { clock })

    private fun config() =
        Config(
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
}

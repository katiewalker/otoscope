package otoscope

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class AppTest {
    @Test
    fun `Send the user to GitHub to sign in, then back to the page they started on with a session cookie`() =
        testApplication {
            application { otoscope(config(Files.createTempDirectory("otoscope")), github.http) }
            val client = noRedirects()

            val login = client.get("/auth/login?returnTo=/acme/widgets/1")
            val state =
                Regex("state=([0-9a-f]+)")
                    .find(login.headers[HttpHeaders.Location]!!)!!
                    .groupValues[1]
            val callback =
                client.get("/auth/callback?code=c&state=$state") {
                    header(HttpHeaders.Cookie, login.cookie("otoscope_signin"))
                }

            assertTrue(
                login.headers[HttpHeaders.Location]!!.startsWith(
                    "https://github.com/login/oauth/authorize?client_id=Iv23test",
                ),
            )
            assertEquals(HttpStatusCode.Found, callback.status)
            assertEquals("/acme/widgets/1", callback.headers[HttpHeaders.Location])
            assertTrue("HttpOnly" in callback.setCookie("otoscope_session"))
        }

    @Test
    fun `Refuse a sign-in callback whose state isn't the one otoscope sent to GitHub`() =
        testApplication {
            application { otoscope(config(Files.createTempDirectory("otoscope")), github.http) }
            val client = noRedirects()
            val login = client.get("/auth/login")

            val callback =
                client.get("/auth/callback?code=c&state=not-the-state-otoscope-sent") {
                    header(HttpHeaders.Cookie, login.cookie("otoscope_signin"))
                }

            assertEquals(HttpStatusCode.BadRequest, callback.status)
        }

    @Test
    fun `Keep the user signed in across a restart`() {
        github.user =
            FakeGitHub.User(
                id = 42,
                login = "rin-reviewer",
                name = "Rin Reviewer",
                avatarUrl = "https://avatars.example/rin.png",
            )
        github.signInTokens = FakeGitHub.Tokens(access = "ghu_rin", refresh = "ghr_rin")
        val dir = Files.createTempDirectory("otoscope")

        var cookie = ""
        testApplication {
            application { otoscope(config(dir), github.http) }
            cookie = signIn()
        }
        var viewer = ""
        testApplication { // A new app instance, as after a restart.
            application { otoscope(config(dir), github.http) }
            viewer =
                client.get("/api/GetViewer") { header(HttpHeaders.Cookie, cookie) }.bodyAsText()
        }

        assertEquals(
            """{"viewer":{"username":"rin-reviewer","avatarUrl":"https://avatars.example/rin.png","name":"Rin Reviewer"}}""",
            viewer,
        )
        assertEquals("ghu_rin", tokensOnDisk(dir, userId = 42)?.accessToken)
    }

    @Test
    fun `Sign out only the browser that signs out, and keep the user's tokens for their other browsers`() {
        github.user = github.user.copy(id = 42)
        github.signInTokens = FakeGitHub.Tokens(access = "ghu_rin", refresh = "ghr_rin")
        val dir = Files.createTempDirectory("otoscope")

        var clearedCookie = ""
        var phoneStatus = HttpStatusCode.OK
        testApplication {
            application { otoscope(config(dir), github.http) }
            val laptop = signIn()
            val phone = signIn()
            val out = noRedirects().post("/auth/logout") { header(HttpHeaders.Cookie, laptop) }
            clearedCookie = out.setCookie("otoscope_session")
            phoneStatus = client.get("/api/GetViewer") { header(HttpHeaders.Cookie, phone) }.status
        }

        assertTrue("Max-Age=0" in clearedCookie, clearedCookie)
        assertEquals(HttpStatusCode.OK, phoneStatus)
        assertEquals("ghu_rin", tokensOnDisk(dir, userId = 42)?.accessToken)
    }

    @Test
    fun `Answer 401 to API calls from a browser that isn't signed in`() = testApplication {
        application { otoscope(config(Files.createTempDirectory("otoscope")), github.http) }

        val r = client.get("/api/GetViewer")

        assertEquals(HttpStatusCode.Unauthorized, r.status)
        assertTrue("message" in r.bodyAsText())
    }

    @Test
    fun `Answer the health check`() = testApplication {
        application { otoscope(config(Files.createTempDirectory("otoscope")), github.http) }

        val r = client.get("/healthz")

        assertEquals("ok", r.bodyAsText())
    }

    @Test
    fun `Serve the web app at any address, so the browser can route it`() {
        val web = Files.createTempDirectory("web")
        Files.writeString(web.resolve("index.html"), "<p>otoscope</p>")

        val pages = mutableMapOf<String, String>()
        testApplication {
            application {
                otoscope(
                    config(Files.createTempDirectory("otoscope")).copy(webDir = web),
                    github.http,
                )
            }
            for (path in listOf("/", "/acme/widgets/1")) pages[path] = client.get(path).bodyAsText()
        }

        assertEquals(mapOf("/" to "<p>otoscope</p>", "/acme/widgets/1" to "<p>otoscope</p>"), pages)
    }

    // Tests set up what this fake GitHub answers.
    private val github = FakeGitHub()

    private fun config(dir: Path) =
        Config(
            publicUrl = "http://localhost",
            port = 0,
            dataDir = dir,
            webDir = null,
            githubClientId = "Iv23test",
            githubClientSecret = "client-secret",
            sessionKey = ByteArray(32) { 1 },
            tokenKey = TOKEN_KEY,
        )

    private fun tokensOnDisk(dir: Path, userId: Long) = runBlocking {
        TokenStore(dir.resolve("tokens.enc"), TOKEN_KEY).user(userId)
    }

    private fun ApplicationTestBuilder.noRedirects() = createClient { followRedirects = false }

    /** Signs in through the fake GitHub, as a browser would, and returns the session cookie. */
    private suspend fun ApplicationTestBuilder.signIn(): String {
        val client = noRedirects()
        val login = client.get("/auth/login")
        val state =
            Regex("state=([0-9a-f]+)").find(login.headers[HttpHeaders.Location]!!)!!.groupValues[1]
        val callback =
            client.get("/auth/callback?code=c&state=$state") {
                header(HttpHeaders.Cookie, login.cookie("otoscope_signin"))
            }
        return callback.cookie("otoscope_session")
    }

    /** The whole Set-Cookie header for the cookie called [name]. */
    private fun HttpResponse.setCookie(name: String) =
        headers.getAll(HttpHeaders.SetCookie)!!.first { it.startsWith("$name=") }

    /** The cookie called [name], as a browser would send it back. */
    private fun HttpResponse.cookie(name: String) = setCookie(name).substringBefore(";")

    private companion object {
        val TOKEN_KEY = ByteArray(32) { 2 }
    }
}

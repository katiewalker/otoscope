package otoscope

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppTest {
    @Test fun `sign in, survive restart, sign out deletes tokens`() {
        val dir = Files.createTempDirectory("otoscope")
        var cookie = ""
        testApplication {
            application { otoscope(config(dir), fakeGitHub) }
            cookie = signIn()
            val me = client.get("/api/GetViewer") { header(HttpHeaders.Cookie, cookie) }.bodyAsText()
            assertEquals("""{"viewer":{"username":"rin-reviewer","avatarUrl":"https://avatars.example/rin.png","name":"Rin Reviewer"}}""", me)
        }
        val store = TokenStore(dir.resolve("tokens.enc"), ByteArray(32) { 2 })
        assertEquals("ghu_a", runBlocking { store.user(42) }?.accessToken)

        // A new app instance (a restart) still knows the session.
        testApplication {
            application { otoscope(config(dir), fakeGitHub) }
            val client = noRedirects()
            val out = client.post("/auth/logout") { header(HttpHeaders.Cookie, cookie) }
            assertEquals(HttpStatusCode.NoContent, out.status)
            assertEquals(1, revoked.size)
            val after = client.get("/api/GetViewer") { header(HttpHeaders.Cookie, cookie) }
            assertEquals(HttpStatusCode.Unauthorized, after.status)
        }
        val reread = TokenStore(dir.resolve("tokens.enc"), ByteArray(32) { 2 })
        assertNull(runBlocking { reread.user(42) })
    }

    @Test fun `a cookie from before signing out stays signed out after signing in again`() = testApplication {
        application { otoscope(config(Files.createTempDirectory("otoscope")), fakeGitHub) }
        val old = signIn()
        val second = signIn()
        assertEquals(HttpStatusCode.OK, client.get("/api/GetViewer") { header(HttpHeaders.Cookie, old) }.status)
        noRedirects().post("/auth/logout") { header(HttpHeaders.Cookie, second) }
        signIn()
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/GetViewer") { header(HttpHeaders.Cookie, old) }.status)
    }

    @Test fun `api calls need a session`() = testApplication {
        application { otoscope(config(Files.createTempDirectory("otoscope")), fakeGitHub) }
        val r = client.get("/api/GetViewer")
        assertEquals(HttpStatusCode.Unauthorized, r.status)
        assertTrue("message" in r.bodyAsText())
    }

    @Test fun `webhook checks signature, ignores replays, handles revoke`() {
        val dir = Files.createTempDirectory("otoscope")
        testApplication {
            application { otoscope(config(dir), fakeGitHub) }
            signIn()
            suspend fun hook(body: String, id: String, sig: String, event: String = "ping") = client.post("/webhook/github") {
                header("X-GitHub-Event", event); header("X-GitHub-Delivery", id); header("X-Hub-Signature-256", sig)
                setBody(body)
            }.status
            val ping = """{"zen":"Keep it logically awesome."}"""
            assertEquals(HttpStatusCode.Unauthorized, hook(ping, "d1", sign(ping, "wrong")))
            assertEquals(HttpStatusCode.Accepted, hook(ping, "d1", sign(ping)))
            assertEquals(HttpStatusCode.Accepted, hook(ping, "d1", sign(ping)))

            assertNotNull(TokenStore(dir.resolve("tokens.enc"), ByteArray(32) { 2 }).user(42))
            val revoke = """{"action":"revoked","sender":{"id":42,"login":"rin-reviewer"}}"""
            assertEquals(HttpStatusCode.Accepted, hook(revoke, "d2", sign(revoke), "github_app_authorization"))
            assertNull(TokenStore(dir.resolve("tokens.enc"), ByteArray(32) { 2 }).user(42))
        }
    }

    @Test fun `GetChangeList answers 400 for a missing or non-numeric CL number`() = testApplication {
        application { otoscope(config(Files.createTempDirectory("otoscope")), fakeGitHub) }
        val cookie = signIn()
        for (query in listOf("owner=acme&repo=widgets", "owner=acme&repo=widgets&changeListNumber=one")) {
            val r = client.get("/api/GetChangeList?$query") { header(HttpHeaders.Cookie, cookie) }
            assertEquals(HttpStatusCode.BadRequest, r.status, query)
        }
    }

    @Test fun `health check answers`() = testApplication {
        application { otoscope(config(Files.createTempDirectory("otoscope")), fakeGitHub) }
        assertEquals("ok", client.get("/healthz").bodyAsText())
    }

    @Test fun `serves the web app at any address so browser routing works`() {
        val web = Files.createTempDirectory("web")
        Files.writeString(web.resolve("index.html"), "<p>otoscope</p>")
        testApplication {
            application { otoscope(config(Files.createTempDirectory("otoscope")).copy(webDir = web), fakeGitHub) }
            for (path in listOf("/", "/acme/widgets/1")) {
                val r = client.get(path)
                assertEquals(HttpStatusCode.OK, r.status, path)
                assertEquals("<p>otoscope</p>", r.bodyAsText(), path)
            }
        }
    }

    // A fake GitHub, and the sign-in and webhook signing the tests share.

    private fun config(dir: Path) = Config(
        publicUrl = "http://localhost",
        port = 0,
        dataDir = dir,
        webDir = null,
        githubClientId = "Iv23test",
        githubClientSecret = "client-secret",
        webhookSecret = "hook-secret",
        sessionKey = ByteArray(32) { 1 },
        tokenKey = ByteArray(32) { 2 },
    )

    /** Fakes GitHub's token exchange, the GraphQL viewer query and token revocation. */
    private val revoked = mutableListOf<String>()
    private val fakeGitHub = HttpClient(MockEngine { req ->
        val json = headersOf(HttpHeaders.ContentType, "application/json")
        when (req.url.encodedPath) {
            "/login/oauth/access_token" -> respond(
                """{"access_token":"ghu_a","expires_in":28800,"refresh_token":"ghr_r","refresh_token_expires_in":15724800}""",
                headers = json,
            )
            "/graphql" -> respond(
                """{"data":{"viewer":{"databaseId":42,"login":"rin-reviewer","name":"Rin Reviewer","avatarUrl":"https://avatars.example/rin.png"}}}""",
                headers = json,
            )
            "/applications/Iv23test/token" -> { revoked += req.url.toString(); respond("", HttpStatusCode.NoContent) }
            else -> respond("", HttpStatusCode.NotFound)
        }
    }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }

    private fun ApplicationTestBuilder.noRedirects() = createClient { followRedirects = false }

    /** Runs the sign-in flow and returns the session cookie header. */
    private suspend fun ApplicationTestBuilder.signIn(): String {
        val client = noRedirects()
        val login = client.get("/auth/login?returnTo=/acme/widgets/1")
        assertEquals(HttpStatusCode.Found, login.status)
        val location = login.headers[HttpHeaders.Location]!!
        assertTrue(location.startsWith("https://github.com/login/oauth/authorize?client_id=Iv23test"))
        val state = Regex("state=([0-9a-f]+)").find(location)!!.groupValues[1]
        val stateCookie = login.headers.getAll(HttpHeaders.SetCookie)!!.first { it.startsWith("otoscope_signin=") }.substringBefore(";")

        val wrong = client.get("/auth/callback?code=c&state=nope") { header(HttpHeaders.Cookie, stateCookie) }
        assertEquals(HttpStatusCode.BadRequest, wrong.status)

        val cb = client.get("/auth/callback?code=c&state=$state") { header(HttpHeaders.Cookie, stateCookie) }
        assertEquals(HttpStatusCode.Found, cb.status)
        assertEquals("/acme/widgets/1", cb.headers[HttpHeaders.Location])
        val session = cb.headers.getAll(HttpHeaders.SetCookie)!!.first { it.startsWith("otoscope_session=") }
        assertTrue("HttpOnly" in session)
        return session.substringBefore(";")
    }

    private fun sign(body: String, secret: String = "hook-secret"): String {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret.toByteArray(), "HmacSHA256")) }
        return "sha256=" + mac.doFinal(body.toByteArray()).toHex()
    }
}

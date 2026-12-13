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
    @Test fun `Keep the user signed in across a restart`() {
        val dir = Files.createTempDirectory("otoscope")
        var cookie = ""
        testApplication {
            application { otoscope(config(dir), fakeGitHub) }
            cookie = signIn()
            val me = client.get("/api/GetViewer") { header(HttpHeaders.Cookie, cookie) }.bodyAsText()
            assertEquals("""{"viewer":{"username":"rin-reviewer","avatarUrl":"$RIN_AVATAR","name":"Rin Reviewer"}}""", me)
        }
        assertEquals(ACCESS_TOKEN_FROM_SIGN_IN, tokensOnDisk(dir)?.accessToken)

        // A new app instance, as after a restart.
        testApplication {
            application { otoscope(config(dir), fakeGitHub) }
            assertEquals(HttpStatusCode.OK, client.get("/api/GetViewer") { header(HttpHeaders.Cookie, cookie) }.status)
        }
    }

    @Test fun `Sign out only the browser that signs out, and keep the user's tokens for their other browsers`() {
        val dir = Files.createTempDirectory("otoscope")
        testApplication {
            application { otoscope(config(dir), fakeGitHub) }
            val laptop = signIn()
            val phone = signIn()

            val out = noRedirects().post("/auth/logout") { header(HttpHeaders.Cookie, laptop) }
            assertEquals(HttpStatusCode.NoContent, out.status)
            val cleared = out.headers.getAll(HttpHeaders.SetCookie)!!.first { it.startsWith("otoscope_session=") }
            assertTrue("Max-Age=0" in cleared, cleared)

            assertEquals(HttpStatusCode.OK, client.get("/api/GetViewer") { header(HttpHeaders.Cookie, phone) }.status)
        }
        assertEquals(ACCESS_TOKEN_FROM_SIGN_IN, tokensOnDisk(dir)?.accessToken)
    }

    @Test fun `Answer 401 to API calls from a browser that isn't signed in`() = testApplication {
        application { otoscope(config(Files.createTempDirectory("otoscope")), fakeGitHub) }
        val r = client.get("/api/GetViewer")
        assertEquals(HttpStatusCode.Unauthorized, r.status)
        assertTrue("message" in r.bodyAsText())
    }

    @Test fun `Refuse a webhook delivery that isn't signed with the webhook secret`() = testApplication {
        application { otoscope(config(Files.createTempDirectory("otoscope")), fakeGitHub) }
        val ping = """{"zen":"Keep it logically awesome."}"""
        assertEquals(HttpStatusCode.Unauthorized, webhook(ping, delivery = "d1", signature = sign(ping, secret = "not-the-webhook-secret")))
    }

    @Test fun `Accept a webhook delivery signed with the webhook secret, and accept GitHub's redelivery of it`() = testApplication {
        application { otoscope(config(Files.createTempDirectory("otoscope")), fakeGitHub) }
        val ping = """{"zen":"Keep it logically awesome."}"""
        assertEquals(HttpStatusCode.Accepted, webhook(ping, delivery = "d1", signature = sign(ping)))
        assertEquals(HttpStatusCode.Accepted, webhook(ping, delivery = "d1", signature = sign(ping)))
    }

    @Test fun `Delete the user's tokens when GitHub reports that they revoked otoscope`() {
        val dir = Files.createTempDirectory("otoscope")
        testApplication {
            application { otoscope(config(dir), fakeGitHub) }
            signIn()
            assertNotNull(tokensOnDisk(dir))
            val revoked = """{"action":"revoked","sender":{"id":$RIN_ID,"login":"rin-reviewer"}}"""
            assertEquals(HttpStatusCode.Accepted, webhook(revoked, delivery = "d2", signature = sign(revoked), event = "github_app_authorization"))
        }
        assertNull(tokensOnDisk(dir))
    }

    @Test fun `Answer 400 to GetChangeList when the CL number is missing or isn't a number`() = testApplication {
        application { otoscope(config(Files.createTempDirectory("otoscope")), fakeGitHub) }
        val cookie = signIn()
        for (query in listOf("owner=acme&repo=widgets", "owner=acme&repo=widgets&changeListNumber=one")) {
            val r = client.get("/api/GetChangeList?$query") { header(HttpHeaders.Cookie, cookie) }
            assertEquals(HttpStatusCode.BadRequest, r.status, query)
        }
    }

    @Test fun `Answer the health check`() = testApplication {
        application { otoscope(config(Files.createTempDirectory("otoscope")), fakeGitHub) }
        assertEquals("ok", client.get("/healthz").bodyAsText())
    }

    @Test fun `Serve the web app at any address, so the browser can route it`() {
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

    // A fake GitHub where Rin Reviewer signs in, and the sign-in flow and webhook signing the tests share.

    private fun config(dir: Path) = Config(
        publicUrl = "http://localhost",
        port = 0,
        dataDir = dir,
        webDir = null,
        githubClientId = "Iv23test",
        githubClientSecret = "client-secret",
        webhookSecret = WEBHOOK_SECRET,
        sessionKey = ByteArray(32) { 1 },
        tokenKey = TOKEN_KEY,
    )

    private fun tokensOnDisk(dir: Path) = runBlocking { TokenStore(dir.resolve("tokens.enc"), TOKEN_KEY).user(RIN_ID) }

    private val fakeGitHub = HttpClient(MockEngine { req ->
        val json = headersOf(HttpHeaders.ContentType, "application/json")
        when (req.url.encodedPath) {
            "/login/oauth/access_token" -> respond(
                """{"access_token":"$ACCESS_TOKEN_FROM_SIGN_IN","expires_in":28800,"refresh_token":"ghr_from_sign_in","refresh_token_expires_in":15724800}""",
                headers = json,
            )
            "/graphql" -> respond(
                """{"data":{"viewer":{"databaseId":$RIN_ID,"login":"rin-reviewer","name":"Rin Reviewer","avatarUrl":"$RIN_AVATAR"}}}""",
                headers = json,
            )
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

        // GitHub always sends back the state otoscope gave it, so any other state is refused.
        val wrong = client.get("/auth/callback?code=c&state=nope") { header(HttpHeaders.Cookie, stateCookie) }
        assertEquals(HttpStatusCode.BadRequest, wrong.status)

        val cb = client.get("/auth/callback?code=c&state=$state") { header(HttpHeaders.Cookie, stateCookie) }
        assertEquals(HttpStatusCode.Found, cb.status)
        assertEquals("/acme/widgets/1", cb.headers[HttpHeaders.Location])
        val session = cb.headers.getAll(HttpHeaders.SetCookie)!!.first { it.startsWith("otoscope_session=") }
        assertTrue("HttpOnly" in session)
        return session.substringBefore(";")
    }

    private suspend fun ApplicationTestBuilder.webhook(body: String, delivery: String, signature: String, event: String = "ping") =
        client.post("/webhook/github") {
            header("X-GitHub-Event", event)
            header("X-GitHub-Delivery", delivery)
            header("X-Hub-Signature-256", signature)
            setBody(body)
        }.status

    /** Signs a webhook body the way GitHub does. */
    private fun sign(body: String, secret: String = WEBHOOK_SECRET): String {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret.toByteArray(), "HmacSHA256")) }
        return "sha256=" + mac.doFinal(body.toByteArray()).toHex()
    }

    private companion object {
        const val WEBHOOK_SECRET = "webhook-secret"
        const val RIN_ID = 42L
        const val RIN_AVATAR = "https://avatars.example/rin.png"
        const val ACCESS_TOKEN_FROM_SIGN_IN = "ghu_from_sign_in"
        val TOKEN_KEY = ByteArray(32) { 2 }
    }
}

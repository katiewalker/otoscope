package otoscope

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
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
        github.user = FakeGitHub.User(id = 42, login = "rin-reviewer", name = "Rin Reviewer", avatarUrl = "https://avatars.example/rin.png")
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
            viewer = client.get("/api/GetViewer") { header(HttpHeaders.Cookie, cookie) }.bodyAsText()
        }

        assertEquals("""{"viewer":{"username":"rin-reviewer","avatarUrl":"https://avatars.example/rin.png","name":"Rin Reviewer"}}""", viewer)
        assertEquals("ghu_rin", tokensOnDisk(dir, userId = 42)?.accessToken)
    }

    @Test fun `Sign out only the browser that signs out, and keep the user's tokens for their other browsers`() {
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
            clearedCookie = out.headers.getAll(HttpHeaders.SetCookie)!!.first { it.startsWith("otoscope_session=") }
            phoneStatus = client.get("/api/GetViewer") { header(HttpHeaders.Cookie, phone) }.status
        }

        assertTrue("Max-Age=0" in clearedCookie, clearedCookie)
        assertEquals(HttpStatusCode.OK, phoneStatus)
        assertEquals("ghu_rin", tokensOnDisk(dir, userId = 42)?.accessToken)
    }

    @Test fun `Answer 401 to API calls from a browser that isn't signed in`() = testApplication {
        application { otoscope(config(Files.createTempDirectory("otoscope")), github.http) }

        val r = client.get("/api/GetViewer")

        assertEquals(HttpStatusCode.Unauthorized, r.status)
        assertTrue("message" in r.bodyAsText())
    }

    @Test fun `Refuse a webhook delivery that isn't signed with the webhook secret`() = testApplication {
        application { otoscope(config(Files.createTempDirectory("otoscope")), github.http) }
        val ping = """{"zen":"Keep it logically awesome."}"""
        val wrongSignature = sign(ping, secret = "not-the-webhook-secret")

        val status = webhook(ping, delivery = "d1", signature = wrongSignature)

        assertEquals(HttpStatusCode.Unauthorized, status)
    }

    @Test fun `Accept a webhook delivery signed with the webhook secret, and accept GitHub's redelivery of it`() = testApplication {
        application { otoscope(config(Files.createTempDirectory("otoscope")), github.http) }
        val ping = """{"zen":"Keep it logically awesome."}"""

        val first = webhook(ping, delivery = "d1", signature = sign(ping, secret = WEBHOOK_SECRET))
        val redelivery = webhook(ping, delivery = "d1", signature = sign(ping, secret = WEBHOOK_SECRET))

        assertEquals(HttpStatusCode.Accepted, first)
        assertEquals(HttpStatusCode.Accepted, redelivery)
    }

    @Test fun `Delete the user's tokens when GitHub reports that they revoked otoscope`() {
        github.user = github.user.copy(id = 42, login = "rin-reviewer")
        val dir = Files.createTempDirectory("otoscope")
        val revoked = """{"action":"revoked","sender":{"id":42,"login":"rin-reviewer"}}"""

        var tokensBefore: UserTokens? = null
        var status = HttpStatusCode.OK
        testApplication {
            application { otoscope(config(dir), github.http) }
            signIn()
            tokensBefore = tokensOnDisk(dir, userId = 42)
            status = webhook(revoked, delivery = "d2", signature = sign(revoked, secret = WEBHOOK_SECRET), event = "github_app_authorization")
        }

        assertNotNull(tokensBefore)
        assertEquals(HttpStatusCode.Accepted, status)
        assertNull(tokensOnDisk(dir, userId = 42))
    }

    @Test fun `Answer 400 to GetChangeList when the CL number is missing or isn't a number`() = testApplication {
        application { otoscope(config(Files.createTempDirectory("otoscope")), github.http) }
        val cookie = signIn()
        val missing = "owner=acme&repo=widgets"
        val notANumber = "owner=acme&repo=widgets&changeListNumber=one"

        val statuses = listOf(missing, notANumber).map { client.get("/api/GetChangeList?$it") { header(HttpHeaders.Cookie, cookie) }.status }

        assertEquals(listOf(HttpStatusCode.BadRequest, HttpStatusCode.BadRequest), statuses)
    }

    @Test fun `Answer the health check`() = testApplication {
        application { otoscope(config(Files.createTempDirectory("otoscope")), github.http) }

        val r = client.get("/healthz")

        assertEquals("ok", r.bodyAsText())
    }

    @Test fun `Serve the web app at any address, so the browser can route it`() {
        val web = Files.createTempDirectory("web")
        Files.writeString(web.resolve("index.html"), "<p>otoscope</p>")

        val pages = mutableMapOf<String, String>()
        testApplication {
            application { otoscope(config(Files.createTempDirectory("otoscope")).copy(webDir = web), github.http) }
            for (path in listOf("/", "/acme/widgets/1")) pages[path] = client.get(path).bodyAsText()
        }

        assertEquals(mapOf("/" to "<p>otoscope</p>", "/acme/widgets/1" to "<p>otoscope</p>"), pages)
    }

    // Tests set up what this fake GitHub answers.
    private val github = FakeGitHub()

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

    private fun tokensOnDisk(dir: Path, userId: Long) = runBlocking { TokenStore(dir.resolve("tokens.enc"), TOKEN_KEY).user(userId) }

    private fun ApplicationTestBuilder.noRedirects() = createClient { followRedirects = false }

    /** Runs the sign-in flow, checking each step, and returns the session cookie header. */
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
    private fun sign(body: String, secret: String): String {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret.toByteArray(), "HmacSHA256")) }
        return "sha256=" + mac.doFinal(body.toByteArray()).toHex()
    }

    private companion object {
        const val WEBHOOK_SECRET = "webhook-secret"
        val TOKEN_KEY = ByteArray(32) { 2 }
    }
}

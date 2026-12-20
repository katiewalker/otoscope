package otoscope

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.utils.io.readUTF8Line
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import otoscope.GitHubJson.pullRequest
import otoscope.GitHubJson.repositoryPullRequest
import otoscope.GitHubJson.review
import otoscope.GitHubJson.searchPage
import otoscope.api.model.GetDiffResponse
import otoscope.api.model.Line
import otoscope.api.model.ListChangeListsResponse
import otoscope.api.model.Row
import otoscope.repos.Git
import otoscope.repos.LocalRepository
import otoscope.repos.RepoCopies
import otoscope.types.ChangeListId
import otoscope.types.GitHubUser
import otoscope.webhooks.ChangeBus
import otoscope.webhooks.ChangeKind
import otoscope.webhooks.ChangeListChange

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
    fun `List the CLs waiting on the user in GitHub's order, with GitHub's cursor and search limit`() {
        github.user =
            FakeGitHub.User(
                id = 42,
                login = "rin-reviewer",
                name = "Rin Reviewer",
                avatarUrl = "https://avatars.example/rin.png",
            )
        val sam =
            GitHubUser(
                login = "sam-author",
                name = "Sam Ortega",
                avatarUrl = "https://avatars.example/sam.png",
            )
        val rin =
            GitHubUser(
                login = "rin-reviewer",
                name = "Rin Reviewer",
                avatarUrl = "https://avatars.example/rin.png",
            )
        github.searchPage =
            searchPage(
                found = 1001,
                hasNextPage = true,
                endCursor = "cursor-after-this-page",
                pullRequest(
                    number = 1,
                    title = "Opened first",
                    author = sam,
                    openedAt = "2026-12-01T00:00:00Z",
                ),
                pullRequest(
                    number = 2,
                    title = "Opened later",
                    author = sam,
                    openedAt = "2026-12-03T00:00:00Z",
                ),
                pullRequest(
                    number = 3,
                    title = "Rin's own",
                    author = rin,
                    openedAt = "2026-12-04T00:00:00Z",
                ),
                pullRequest(
                    number = 4,
                    title = "Reviewed, nothing new",
                    author = sam,
                    openedAt = "2026-12-04T00:00:00Z",
                ) {
                    userReview = review(at = "2026-12-05T00:00:00Z")
                },
            )

        var page: ListChangeListsResponse? = null
        testApplication {
            application { otoscope(config(Files.createTempDirectory("otoscope")), github.http) }
            val cookie = signIn()
            val r =
                client.get("/api/ListChangeLists?resumeToken=cursor-from-the-last-page") {
                    header(HttpHeaders.Cookie, cookie)
                }
            page = Json.decodeFromString<ListChangeListsResponse>(r.bodyAsText())
        }

        assertEquals(listOf(1, 2), page?.changeLists?.map { it.changeList.changeListNumber })
        assertEquals("cursor-after-this-page", page?.resumeToken)
        assertEquals(true, page?.searchLimitReached)
        assertTrue(
            github.graphqlRequests.any { """"cursor":"cursor-from-the-last-page"""" in it },
            github.graphqlRequests.toString(),
        )
    }

    @Test
    fun `Answer 400 to GetChangeList when the CL number is missing or isn't a number`() =
        testApplication {
            application { otoscope(config(Files.createTempDirectory("otoscope")), github.http) }
            val cookie = signIn()
            val missing = "owner=acme&repo=widgets"
            val notANumber = "owner=acme&repo=widgets&changeListNumber=one"

            val statuses =
                listOf(missing, notANumber).map {
                    client
                        .get("/api/GetChangeList?$it") { header(HttpHeaders.Cookie, cookie) }
                        .status
                }

            assertEquals(listOf(HttpStatusCode.BadRequest, HttpStatusCode.BadRequest), statuses)
        }

    @Test
    fun `Answer 404 to GetChangeList when GitHub can't find the CL or the user can't see it`() =
        testApplication {
            application { otoscope(config(Files.createTempDirectory("otoscope")), github.http) }
            val cookie = signIn()

            val status =
                client
                    .get("/api/GetChangeList?owner=acme&repo=secret&changeListNumber=7") {
                        header(HttpHeaders.Cookie, cookie)
                    }
                    .status

            assertEquals(HttpStatusCode.NotFound, status)
        }

    @Test
    fun `Answer GetDiff with only what the CL changed, leaving out what main changed since`() =
        testApplication {
            // main:  A --- B
            //         \     \
            // pr:      C --- D (merges main)
            val remote = LocalRepository(Files.createTempDirectory("remote"))
            remote.commit("Add files", mapOf("a.txt" to textOf("one", "two", "three")))
            remote.branchCommit("pr", "Edit a", mapOf("a.txt" to textOf("one", "TWO", "three")))
            remote.branchCommit("main", "Edit main", mapOf("m.txt" to textOf("from main")))
            val head = remote.merge("pr", "main")
            remote.git("update-ref", "refs/pull/7/head", head)
            github.repositoryAnswer = """{"data":{"repository":{"nameWithOwner":"acme/widgets"}}}"""
            github.baseBranchAnswer =
                """{"data":{"repository":{"pullRequest":{"baseRefName":"main"}}}}"""
            application {
                otoscope(config(Files.createTempDirectory("otoscope")), github.http) {
                    it.repoCopies(remote)
                }
            }
            val cookie = signIn()

            val response =
                client.get(
                    "/api/GetDiff?owner=acme&repo=widgets&changeListNumber=7&view=WHOLE_PR",
                ) {
                    header(HttpHeaders.Cookie, cookie)
                }

            assertEquals(HttpStatusCode.OK, response.status)
            val diff = Json.decodeFromString<GetDiffResponse>(response.bodyAsText())
            assertEquals(listOf("a.txt"), diff.files.map { it.path })
            assertEquals(3, diff.files.single().lineCount)
            assertEquals(
                listOf(
                    Row(changed = false, old = Line(1, "one"), new = Line(1, "one")),
                    Row(changed = true, old = Line(2, "two"), new = Line(2, "TWO")),
                    Row(changed = false, old = Line(3, "three"), new = Line(3, "three")),
                ),
                diff.files.single().hunks.single().rows,
            )
        }

    @Test
    fun `Answer 404 to GetDiff when GitHub can't find the CL or the user can't see it`() =
        testApplication {
            application { otoscope(config(Files.createTempDirectory("otoscope")), github.http) }
            val cookie = signIn()

            val status =
                client
                    .get("/api/GetDiff?owner=acme&repo=secret&changeListNumber=7&view=WHOLE_PR") {
                        header(HttpHeaders.Cookie, cookie)
                    }
                    .status

            assertEquals(HttpStatusCode.NotFound, status)
        }

    @Test
    fun `Answer 400 to GetDiff when the view is missing, unknown or not supported yet`() =
        testApplication {
            application { otoscope(config(Files.createTempDirectory("otoscope")), github.http) }
            val cookie = signIn()
            val cl = "owner=acme&repo=widgets&changeListNumber=7"

            val statuses =
                listOf("", "&view=SIDEWAYS", "&view=RANGE&from=a&to=b").map {
                    client.get("/api/GetDiff?$cl$it") { header(HttpHeaders.Cookie, cookie) }.status
                }

            assertEquals(List(3) { HttpStatusCode.BadRequest }, statuses)
        }

    @Test
    fun `Refuse a webhook delivery that isn't signed with the webhook secret`() = testApplication {
        application { otoscope(config(Files.createTempDirectory("otoscope")), github.http) }
        val ping = """{"zen":"Keep it logically awesome."}"""
        val wrongSignature = sign(ping, secret = "not-the-webhook-secret")

        val status = webhook(ping, delivery = "d1", signature = wrongSignature)

        assertEquals(HttpStatusCode.Unauthorized, status)
    }

    @Test
    fun `Accept a webhook delivery signed with the webhook secret, and accept GitHub's redelivery of it`() =
        testApplication {
            application { otoscope(config(Files.createTempDirectory("otoscope")), github.http) }
            val ping = """{"zen":"Keep it logically awesome."}"""

            val first =
                webhook(ping, delivery = "d1", signature = sign(ping, secret = WEBHOOK_SECRET))
            val redelivery =
                webhook(ping, delivery = "d1", signature = sign(ping, secret = WEBHOOK_SECRET))

            assertEquals(HttpStatusCode.Accepted, first)
            assertEquals(HttpStatusCode.Accepted, redelivery)
        }

    @Test
    fun `Delete the user's tokens when GitHub reports that they revoked otoscope`() {
        github.user = github.user.copy(id = 42, login = "rin-reviewer")
        val dir = Files.createTempDirectory("otoscope")
        val revoked = """{"action":"revoked","sender":{"id":42,"login":"rin-reviewer"}}"""

        var tokensBefore: UserTokens? = null
        var status = HttpStatusCode.OK
        testApplication {
            application { otoscope(config(dir), github.http) }
            signIn()
            tokensBefore = tokensOnDisk(dir, userId = 42)
            status =
                webhook(
                    revoked,
                    delivery = "d2",
                    signature = sign(revoked, secret = WEBHOOK_SECRET),
                    event = "github_app_authorization",
                )
        }

        assertNotNull(tokensBefore)
        assertEquals(HttpStatusCode.Accepted, status)
        assertNull(tokensOnDisk(dir, userId = 42))
    }

    @Test
    fun `Stream the missed changes to a watching user, each read as that user from GitHub`() {
        val sam = GitHubUser("sam-author", "Sam Ortega", "https://avatars.example/sam.png")
        github.pullRequestAnswer =
            repositoryPullRequest(
                pullRequest(7, "Add a gear", sam, openedAt = "2026-12-01T00:00:00Z") {
                    reviewRequested = true
                    bodyHtml = "<p>Adds a gear.</p>"
                },
            )
        val changes = ChangeBus(Clock.fixed(Instant.parse("2026-12-19T00:00:00Z"), ZoneOffset.UTC))
        val firstEventId = Instant.parse("2026-12-19T00:00:00Z").toEpochMilli()
        changes.publish(change(7, ChangeKind.OPENED))
        changes.publish(change(7, ChangeKind.PUSHED))
        changes.publish(change(8, ChangeKind.MERGED))

        var stream = emptyList<String>()
        testApplication {
            application {
                otoscope(config(Files.createTempDirectory("otoscope")), github.http, changes)
            }
            val cookie = signIn()
            stream =
                client.readEvents(count = 2) {
                    header(HttpHeaders.Cookie, cookie)
                    header("Last-Event-ID", firstEventId.toString())
                }
        }

        assertEquals(
            listOf(
                "event: ChangeListUpdated" to "id: ${firstEventId + 1}",
                "event: ChangeListRemoved" to "id: ${firstEventId + 2}",
            ),
            stream.map { it.lines().first() to it.lines().last() },
        )
        assertTrue(""""title":"Add a gear"""" in stream[0], stream[0])
        assertTrue(""""changeListNumber":8""" in stream[1], stream[1])
        assertEquals(1, github.graphqlRequests.count { "GetGitHubPullRequest" in it })
    }

    @Test
    fun `Tell a watching browser to reload when its last event ID isn't from this run of the backend`() =
        testApplication {
            application { otoscope(config(Files.createTempDirectory("otoscope")), github.http) }
            val cookie = signIn()

            val stream =
                client.readEvents(count = 1) {
                    header(HttpHeaders.Cookie, cookie)
                    header("Last-Event-ID", "12345")
                }

            assertEquals(listOf("event: ReloadNeeded\ndata: {}"), stream)
        }

    @Test
    fun `Answer 401 to WatchChanges from a browser that isn't signed in`() = testApplication {
        application { otoscope(config(Files.createTempDirectory("otoscope")), github.http) }

        val status = client.get("/api/WatchChanges").status

        assertEquals(HttpStatusCode.Unauthorized, status)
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

    /**
     * Copies [remote] instead of github.com. Git refuses a file:// remote's missing contents unless
     * allowed.
     */
    private fun GitHubApi.repoCopies(remote: LocalRepository) =
        RepoCopies(
            Files.createTempDirectory("copies"),
            this,
            Git(mapOf("GIT_ALLOW_PROTOCOL" to "file")),
            remoteUrl = { remote.url },
        )

    private fun textOf(vararg lines: String) = lines.joinToString(separator = "\n", postfix = "\n")

    private fun config(dir: Path) =
        Config(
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

    private fun change(number: Int, kind: ChangeKind) =
        ChangeListChange(ChangeListId("acme", "widgets", number), kind)

    /** Reads [count] events from a Server-Sent Events stream, then closes it. */
    private suspend fun HttpClient.readEvents(
        count: Int,
        request: HttpRequestBuilder.() -> Unit,
    ): List<String> {
        val events = mutableListOf<String>()
        prepareGet("/api/WatchChanges") { request() }
            .execute { response ->
                val channel = response.bodyAsChannel()
                val lines = mutableListOf<String>()
                while (events.size < count) {
                    val line = channel.readUTF8Line() ?: error("The stream ended after $events")
                    if (line.isNotEmpty() && !line.startsWith(":")) {
                        lines += line // Lines that start with ":" are keep-alive comments.
                    } else if (line.isEmpty() && lines.isNotEmpty()) {
                        events += lines.joinToString("\n")
                        lines.clear()
                    }
                }
            }
        return events
    }

    private suspend fun ApplicationTestBuilder.webhook(
        body: String,
        delivery: String,
        signature: String,
        event: String = "ping",
    ) =
        client
            .post("/webhook/github") {
                header("X-GitHub-Event", event)
                header("X-GitHub-Delivery", delivery)
                header("X-Hub-Signature-256", signature)
                setBody(body)
            }
            .status

    /** Signs a webhook body the way GitHub does. */
    private fun sign(body: String, secret: String): String {
        val mac =
            Mac.getInstance("HmacSHA256").apply {
                init(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
            }
        return "sha256=" + mac.doFinal(body.toByteArray()).toHex()
    }

    /** The whole Set-Cookie header for the cookie called [name]. */
    private fun HttpResponse.setCookie(name: String) =
        headers.getAll(HttpHeaders.SetCookie)!!.first { it.startsWith("$name=") }

    /** The cookie called [name], as a browser would send it back. */
    private fun HttpResponse.cookie(name: String) = setCookie(name).substringBefore(";")

    private companion object {
        const val WEBHOOK_SECRET = "webhook-secret"
        val TOKEN_KEY = ByteArray(32) { 2 }
    }
}

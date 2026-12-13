package otoscope

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import otoscope.api.model.Activity
import otoscope.api.model.ActivityKind
import otoscope.api.model.ChangeListRef
import otoscope.api.model.ChangeListSummary
import otoscope.api.model.Person
import otoscope.api.model.ReasonForShowing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class GitHubApiTest {
    @Test fun `Send the user's token to GitHub, and return who GitHub says they are`() = runBlocking<Unit> {
        answers += """{"data":{"viewer":{"databaseId":42,"login":"rin-reviewer","name":"Rin Reviewer","avatarUrl":"https://avatars.example/rin.png"}}}"""

        val viewer = github.viewer(accessToken = "ghu_rin")

        assertEquals("Bearer ghu_rin", authorization)
        assertEquals(GitHubApi.Viewer(42, Person(username = "rin-reviewer", name = "Rin Reviewer", avatarUrl = "https://avatars.example/rin.png")), viewer)
    }

    @Test fun `Throw NotSignedIn when GitHub rejects the token`() {
        status = HttpStatusCode.Unauthorized
        answers += """{"message":"Bad credentials"}"""

        val error = runCatching { runBlocking { github.viewer("ghu_revoked") } }.exceptionOrNull()

        assertIs<NotSignedIn>(error)
    }

    @Test fun `Fail the call when GitHub answers with GraphQL errors`() {
        answers += """{"data":null,"errors":[{"message":"Something went wrong"}]}"""

        val e = runCatching { runBlocking { github.viewer("ghu_rin") } }.exceptionOrNull()

        assertIs<IllegalStateException>(e)
        assertEquals("GitHub GraphQL errors: Something went wrong", e?.message)
    }

    @Test fun `Read every page of search results, and keep only the CLs waiting on the user`() = runBlocking<Unit> {
        val rin = UserTokens(userId = 42, login = "rin-reviewer", accessToken = "ghu_rin", accessExpiresAt = 0, refreshToken = "ghr_rin", refreshExpiresAt = 0)
        val sam = Person(username = "sam-author", name = "Sam Ortega", avatarUrl = "https://avatars.example/sam.png")
        val samsCl = pullRequest(number = 7, title = "Add a gear", author = sam, openedAt = "2026-12-01T00:00:00Z", additions = 10, deletions = 2, changedFiles = 3)
        val rinsOwnCl = pullRequest(number = 8, title = "Fix a cog", author = sam.copy(username = "rin-reviewer"), openedAt = "2026-12-02T00:00:00Z")
        answers += searchPage(found = 2, hasNextPage = true, endCursor = "page2", samsCl)
        answers += searchPage(found = 2, hasNextPage = false, endCursor = null, rinsOwnCl)

        val list = github.listChangeLists(rin)

        val samsSummary = ChangeListSummary(
            changeList = ChangeListRef("acme", "widgets", 7),
            title = "Add a gear",
            author = sam,
            reason = ReasonForShowing.NOT_REVIEWED_YET,
            lastActivity = Activity(ActivityKind.OPENED, "2026-12-01T00:00:00Z"),
            additions = 10, deletions = 2, changedFiles = 3,
        )
        assertEquals(listOf(samsSummary), list)
        assertEquals(2, requests.size)
        assertTrue("\"after\":\"page2\"" in requests[1], requests[1])
    }

    @Test fun `Return the CL's summary and description`() = runBlocking<Unit> {
        val rin = UserTokens(userId = 42, login = "rin-reviewer", accessToken = "ghu_rin", accessExpiresAt = 0, refreshToken = "ghr_rin", refreshExpiresAt = 0)
        val sam = Person(username = "sam-author", name = "Sam Ortega", avatarUrl = "https://avatars.example/sam.png")
        val pr = pullRequest(number = 7, title = "Add a gear", author = sam, openedAt = "2026-12-01T00:00:00Z")
        answers += """{"data":{"repository":{"pullRequest":${pr.trimEnd().dropLast(1)},"bodyHTML":"<p>Adds a gear.</p>"}}}}"""

        val cl = github.getChangeList(rin, ChangeListRef("acme", "widgets", 7))

        assertEquals("<p>Adds a gear.</p>", cl.descriptionHtml)
        assertEquals(ChangeListRef("acme", "widgets", 7), cl.summary.changeList)
        assertEquals("Add a gear", cl.summary.title)
        assertEquals(sam, cl.summary.author)
    }

    @Test fun `Throw NotFound when GitHub can't find the CL or the user can't see it`() {
        val rin = UserTokens(userId = 42, login = "rin-reviewer", accessToken = "ghu_rin", accessExpiresAt = 0, refreshToken = "ghr_rin", refreshExpiresAt = 0)
        // GitHub's answer for a repo that doesn't exist or that the user can't see.
        answers += """{"data":{"repository":null},"errors":[{"type":"NOT_FOUND","path":["repository"],"message":"Could not resolve to a Repository with the name 'acme/secret'."}]}"""

        val error = runCatching { runBlocking { github.getChangeList(rin, ChangeListRef("acme", "secret", 7)) } }.exceptionOrNull()

        assertIs<NotFound>(error)
    }

    @Test fun `Fail rather than show part of the list when GitHub finds more CLs than its search returns`() {
        val rin = UserTokens(userId = 42, login = "rin-reviewer", accessToken = "ghu_rin", accessExpiresAt = 0, refreshToken = "ghr_rin", refreshExpiresAt = 0)
        val oneMoreThanSearchReturns = 1001
        answers += searchPage(found = oneMoreThanSearchReturns, hasNextPage = true, endCursor = "page2")

        val e = runCatching { runBlocking { github.listChangeLists(rin) } }.exceptionOrNull()

        assertIs<IllegalStateException>(e)
        assertEquals("GitHub found 1001 CLs for rin-reviewer, more than the 1000 its search returns", e.message)
    }

    // A fake GitHub GraphQL endpoint: tests queue its answers, one per request.

    private var status = HttpStatusCode.OK
    private val answers = ArrayDeque<String>()
    private var authorization: String? = null
    private val requests = mutableListOf<String>()

    private val github = GitHubApi(HttpClient(MockEngine { req ->
        authorization = req.headers[HttpHeaders.Authorization]
        requests += req.body.toByteArray().decodeToString()
        respond(answers.removeFirst(), status, headersOf(HttpHeaders.ContentType, "application/json"))
    }))

    private fun searchPage(found: Int, hasNextPage: Boolean, endCursor: String?, vararg nodes: String) =
        """{"data":{"search":{"issueCount":$found,"pageInfo":{"hasNextPage":$hasNextPage,"endCursor":${endCursor?.let { "\"$it\"" }}},"nodes":[${nodes.joinToString()}]}}}"""

    /** A pull request in acme/widgets with one commit from before it was opened, and no reviews, requests or threads. */
    private fun pullRequest(
        number: Int,
        title: String,
        author: Person,
        openedAt: String,
        additions: Int = 1,
        deletions: Int = 1,
        changedFiles: Int = 1,
    ) = """
        {"__typename":"PullRequest","number":$number,"title":"$title","createdAt":"$openedAt",
         "additions":$additions,"deletions":$deletions,"changedFiles":$changedFiles,
         "repository":{"name":"widgets","owner":{"__typename":"Organization","login":"acme"}},
         "author":{"__typename":"User","login":"${author.username}","avatarUrl":"${author.avatarUrl}","name":"${author.name}"},
         "myReviews":{"nodes":[]},
         "commits":{"nodes":[{"commit":{"oid":"first-commit","committedDate":"2026-11-30T00:00:00Z"}}]},
         "reviewRequests":{"nodes":[]},
         "requestEvents":{"nodes":[]},
         "reviewThreads":{"nodes":[]}}
    """
}

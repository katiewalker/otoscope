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
import otoscope.api.model.Reason
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class GitHubApiTest {
    @Test fun `Send the user's token to GitHub, and return who GitHub says they are`() = runBlocking<Unit> {
        answer = """{"data":{"viewer":{"databaseId":42,"login":"rin-reviewer","name":"Rin Reviewer","avatarUrl":"https://avatars.example/rin.png"}}}"""
        val viewer = github.viewer(accessToken = "ghu_rin")
        assertEquals("Bearer ghu_rin", authorization)
        assertEquals(GitHubApi.Viewer(42, Person(username = "rin-reviewer", name = "Rin Reviewer", avatarUrl = "https://avatars.example/rin.png")), viewer)
    }

    @Test fun `Throw NotSignedIn when GitHub rejects the token`() {
        status = HttpStatusCode.Unauthorized
        answer = """{"message":"Bad credentials"}"""
        assertFailsWith<NotSignedIn> { runBlocking { github.viewer("ghu_revoked") } }
    }

    @Test fun `Fail the call when GitHub answers with GraphQL errors`() {
        answer = """{"data":null,"errors":[{"message":"Something went wrong"}]}"""
        val e = assertFailsWith<IllegalStateException> { runBlocking { github.viewer("ghu_rin") } }
        assertEquals("GitHub GraphQL errors: Something went wrong", e.message)
    }

    @Test fun `Read every page of search results, and keep only the CLs waiting on the user`() = runBlocking<Unit> {
        val sam = Person(username = "sam-author", name = "Sam Ortega", avatarUrl = "https://avatars.example/sam.png")
        val samsCl = pullRequest(number = 7, title = "Add a gear", author = sam, openedAt = "2026-12-01T00:00:00Z")
        val rinsOwnCl = pullRequest(number = 8, title = "Fix a cog", author = rinPerson, openedAt = "2026-12-02T00:00:00Z")
        answers += searchPage(hasNextPage = true, endCursor = "page2", samsCl)
        answers += searchPage(hasNextPage = false, endCursor = null, rinsOwnCl)

        val list = github.listChangeLists(rin)

        val expected = ChangeListSummary(
            changeList = ChangeListRef("acme", "widgets", 7),
            title = "Add a gear",
            author = sam,
            reason = Reason.NOT_REVIEWED_YET,
            lastActivity = Activity(ActivityKind.OPENED, "2026-12-01T00:00:00Z"),
            additions = PR_ADDITIONS, deletions = PR_DELETIONS, changedFiles = PR_CHANGED_FILES,
        )
        assertEquals(listOf(expected), list)
        assertEquals(2, requests.size)
        assertTrue("\"after\":\"page2\"" in requests[1], requests[1])
    }

    @Test fun `Return the CL's summary and description`() = runBlocking<Unit> {
        val pr = pullRequest(number = 7, title = "Add a gear", author = rinPerson, openedAt = "2026-12-01T00:00:00Z")
        answer = """{"data":{"repository":{"pullRequest":${pr.trimEnd().dropLast(1)},"bodyHTML":"<p>Adds a gear.</p>"}}}}"""
        val cl = github.getChangeList(rin, ChangeListRef("acme", "widgets", 7))
        assertEquals("<p>Adds a gear.</p>", cl.descriptionHtml)
        assertEquals("Add a gear", cl.summary.title)
        assertEquals(ChangeListRef("acme", "widgets", 7), cl.summary.changeList)
    }

    @Test fun `Throw NotFound when GitHub can't find the CL or the user can't see it`() {
        // GitHub's answer for a repo that doesn't exist or that the user can't see.
        answer = """{"data":{"repository":null},"errors":[{"type":"NOT_FOUND","path":["repository"],"message":"Could not resolve to a Repository with the name 'acme/secret'."}]}"""
        assertFailsWith<NotFound> { runBlocking { github.getChangeList(rin, ChangeListRef("acme", "secret", 7)) } }
    }

    // A fake GitHub GraphQL endpoint that gives the answers each test sets, in order.

    private val rinPerson = Person(username = "rin-reviewer", name = "Rin Reviewer", avatarUrl = "https://avatars.example/rin.png")
    private val rin = UserTokens(42, "rin-reviewer", "ghu_rin", 0, "ghr_rin", 0, signInId = "rin-sign-in")
    private var status = HttpStatusCode.OK
    private var answer = ""
    private val answers = ArrayDeque<String>()
    private var authorization: String? = null
    private val requests = mutableListOf<String>()

    private val github = GitHubApi(HttpClient(MockEngine { req ->
        authorization = req.headers[HttpHeaders.Authorization]
        requests += req.body.toByteArray().decodeToString()
        respond(answers.removeFirstOrNull() ?: answer, status, headersOf(HttpHeaders.ContentType, "application/json"))
    }))

    private fun searchPage(hasNextPage: Boolean, endCursor: String?, vararg nodes: String) =
        """{"data":{"search":{"pageInfo":{"hasNextPage":$hasNextPage,"endCursor":${endCursor?.let { "\"$it\"" }}},"nodes":[${nodes.joinToString()}]}}}"""

    /** A pull request in acme/widgets with one commit from before it was opened, and no reviews, requests or threads. */
    private fun pullRequest(number: Int, title: String, author: Person, openedAt: String) = """
        {"__typename":"PullRequest","number":$number,"title":"$title","createdAt":"$openedAt",
         "additions":$PR_ADDITIONS,"deletions":$PR_DELETIONS,"changedFiles":$PR_CHANGED_FILES,
         "repository":{"name":"widgets","owner":{"__typename":"Organization","login":"acme"}},
         "author":{"__typename":"User","login":"${author.username}","avatarUrl":"${author.avatarUrl}","name":"${author.name}"},
         "myReviews":{"nodes":[]},
         "commits":{"nodes":[{"commit":{"oid":"first-commit","committedDate":"2026-11-30T00:00:00Z"}}]},
         "reviewRequests":{"nodes":[]},
         "requestEvents":{"nodes":[]},
         "reviewThreads":{"nodes":[]}}
    """

    private companion object {
        const val PR_ADDITIONS = 10
        const val PR_DELETIONS = 2
        const val PR_CHANGED_FILES = 3
    }
}

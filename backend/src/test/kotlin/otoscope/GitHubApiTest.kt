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

    @Test fun `listChangeLists reads every page and keeps CLs waiting on the user`() = runBlocking<Unit> {
        answers += searchPage(hasNextPage = true, endCursor = "page2", pullRequest(number = 7, author = "sam-author"))
        // The user's own CL: not waiting on them, so not on their list.
        answers += searchPage(hasNextPage = false, endCursor = null, pullRequest(number = 8, author = "rin-reviewer"))

        val list = github.listChangeLists(UserTokens(42, "rin-reviewer", "ghu_rin", 0, "ghr_rin", 0, signInId = "s1"))

        assertEquals(
            listOf(
                ChangeListSummary(
                    changeList = ChangeListRef("acme", "widgets", 7),
                    title = "Add a gear",
                    author = Person(username = "sam-author", name = "Sam Ortega", avatarUrl = "https://avatars.example/sam.png"),
                    reason = Reason.NOT_REVIEWED_YET,
                    lastActivity = Activity(ActivityKind.OPENED, "2026-12-01T00:00:00Z"),
                    additions = 10, deletions = 2, changedFiles = 3,
                ),
            ),
            list,
        )
        assertEquals(2, requests.size)
        assertTrue("\"after\":\"page2\"" in requests[1], requests[1])
    }

    // A fake GitHub GraphQL endpoint that gives the answers each test sets, in order.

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

    /** A pull request opened by [author], with one commit and no reviews, requests or threads. */
    private fun pullRequest(number: Int, author: String) = """
        {"__typename":"PullRequest","number":$number,"title":"Add a gear","createdAt":"2026-12-01T00:00:00Z",
         "additions":10,"deletions":2,"changedFiles":3,
         "repository":{"name":"widgets","owner":{"__typename":"Organization","login":"acme"}},
         "author":{"__typename":"User","login":"$author","avatarUrl":"https://avatars.example/sam.png","name":"Sam Ortega"},
         "myReviews":{"nodes":[]},
         "commits":{"nodes":[{"commit":{"oid":"c1","committedDate":"2026-11-30T23:00:00Z"}}]},
         "reviewRequests":{"nodes":[]},
         "requestEvents":{"nodes":[]},
         "reviewThreads":{"nodes":[]}}
    """
}

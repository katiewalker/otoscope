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
import otoscope.api.model.ListChangeListsResponse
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

    @Test fun `Return a page of search results, keeping only the CLs waiting on the user`() = runBlocking<Unit> {
        val samsCl = pullRequest(number = 7, title = "Add a gear", author = sam, openedAt = "2026-12-01T00:00:00Z", additions = 10, deletions = 2, changedFiles = 3)
        val rinsOwnCl = pullRequest(number = 8, title = "Fix a cog", author = sam.copy(username = rin.login), openedAt = "2026-12-02T00:00:00Z")
        answers += searchPage(found = 2, hasNextPage = false, endCursor = null, samsCl, rinsOwnCl)

        val page = github.listChangeLists(rin, page = null)

        val samsSummary = ChangeListSummary(
            changeList = ChangeListRef("acme", "widgets", 7),
            title = "Add a gear",
            author = sam,
            reason = ReasonForShowing.NOT_REVIEWED_YET,
            lastActivity = Activity(ActivityKind.OPENED, "2026-12-01T00:00:00Z"),
            additions = 10, deletions = 2, changedFiles = 3,
        )
        assertEquals(ListChangeListsResponse(changeLists = listOf(samsSummary), nextPage = null, searchLimitReached = false), page)
    }

    @Test fun `Return the CL's summary and description`() = runBlocking<Unit> {
        val pr = pullRequest(number = 7, title = "Add a gear", author = sam, openedAt = "2026-12-01T00:00:00Z")
        answers += """{"data":{"repository":{"pullRequest":${pr.trimEnd().dropLast(1)},"bodyHTML":"<p>Adds a gear.</p>"}}}}"""

        val cl = github.getChangeList(rin, ChangeListRef("acme", "widgets", 7))

        assertEquals("<p>Adds a gear.</p>", cl.descriptionHtml)
        assertEquals(ChangeListRef("acme", "widgets", 7), cl.summary.changeList)
        assertEquals("Add a gear", cl.summary.title)
        assertEquals(sam, cl.summary.author)
    }

    @Test fun `Throw NotFound when GitHub can't find the CL or the user can't see it`() {
        // GitHub's answer for a repo that doesn't exist or that the user can't see.
        answers += """{"data":{"repository":null},"errors":[{"type":"NOT_FOUND","path":["repository"],"message":"Could not resolve to a Repository with the name 'acme/secret'."}]}"""

        val error = runCatching { runBlocking { github.getChangeList(rin, ChangeListRef("acme", "secret", 7)) } }.exceptionOrNull()

        assertIs<NotFound>(error)
    }

    @Test fun `Pass GitHub's cursor back and forth as the next page`() = runBlocking<Unit> {
        answers += searchPage(found = 60, hasNextPage = true, endCursor = "cursor-after-50")
        answers += searchPage(found = 60, hasNextPage = false, endCursor = "cursor-after-60")

        val first = github.listChangeLists(rin, page = null)
        val second = github.listChangeLists(rin, page = first.nextPage)

        assertEquals("cursor-after-50", first.nextPage)
        assertTrue("\"after\":\"cursor-after-50\"" in requests[1], requests[1])
        assertEquals(null, second.nextPage)
    }

    @Test fun `Flag when GitHub finds more CLs than its search returns`() = runBlocking<Unit> {
        val oneMoreThanSearchReturns = 1001
        answers += searchPage(found = oneMoreThanSearchReturns, hasNextPage = true, endCursor = "cursor-after-50")

        val page = github.listChangeLists(rin, page = null)

        assertTrue(page.searchLimitReached)
    }

    @Test fun `Fetch the CL's older threads when GitHub sends only the newest 100`() = runBlocking<Unit> {
        val reviewedAt = "2026-12-02T00:00:00Z"
        val samRepliedAt = "2026-12-03T00:00:00Z"
        val cl = pullRequest(
            number = 7, title = "Add a gear", author = sam, openedAt = "2026-12-01T00:00:00Z",
            myReview = review(at = reviewedAt, onCommit = "first-commit"),
            reviewThreads = newestPage(olderCursor = "older-threads"),
        )
        answers += searchPage(found = 1, hasNextPage = false, endCursor = null, cl)
        answers += """{"data":{"node":{"__typename":"PullRequest","reviewThreads":${newestPage(olderCursor = null,
            thread(id = "rins-thread", startedBy = rin.login, comment(rin.login, reviewedAt), comment(sam.username, samRepliedAt)))}}}}"""

        val list = github.listChangeLists(rin, page = null).changeLists

        assertEquals(Activity(ActivityKind.REPLIED, samRepliedAt), list.single().lastActivity)
        assertTrue("\"before\":\"older-threads\"" in requests[1], requests[1])
    }

    @Test fun `Fetch a thread's older comments when GitHub sends only the newest 100`() = runBlocking<Unit> {
        val reviewedAt = "2026-12-02T00:00:00Z"
        val samRepliedAt = "2026-12-03T00:00:00Z"
        val cl = pullRequest(
            number = 7, title = "Add a gear", author = sam, openedAt = "2026-12-01T00:00:00Z",
            myReview = review(at = reviewedAt, onCommit = "first-commit"),
            reviewThreads = newestPage(olderCursor = null,
                thread(id = "rins-thread", startedBy = rin.login, comment(rin.login, "2026-12-04T00:00:00Z"), olderCursor = "older-comments")),
        )
        answers += searchPage(found = 1, hasNextPage = false, endCursor = null, cl)
        answers += """{"data":{"node":{"__typename":"PullRequestReviewThread","comments":${newestPage(olderCursor = null, comment(sam.username, samRepliedAt))}}}}"""

        val list = github.listChangeLists(rin, page = null).changeLists

        assertEquals(Activity(ActivityKind.REPLIED, samRepliedAt), list.single().lastActivity)
        assertTrue("\"id\":\"rins-thread\"" in requests[1] && "\"before\":\"older-comments\"" in requests[1], requests[1])
    }

    @Test fun `Fetch the rest of the CL's review requests when there are more than 100`() = runBlocking<Unit> {
        val reviewedAt = "2026-12-02T00:00:00Z"
        val askedAgainAt = "2026-12-03T00:00:00Z"
        val cl = pullRequest(
            number = 7, title = "Add a gear", author = sam, openedAt = "2026-12-01T00:00:00Z",
            myReview = review(at = reviewedAt, onCommit = "first-commit"),
            reviewRequests = firstPage(nextCursor = "more-requests", requested("kai-reviewer")),
            requestEvents = newestPage(olderCursor = null, requestEvent(rin.login, askedAgainAt)),
        )
        answers += searchPage(found = 1, hasNextPage = false, endCursor = null, cl)
        answers += """{"data":{"node":{"__typename":"PullRequest","reviewRequests":${firstPage(nextCursor = null, requested(rin.login))}}}}"""

        val list = github.listChangeLists(rin, page = null).changeLists

        assertEquals(Activity(ActivityKind.REVIEW_REQUESTED, askedAgainAt), list.single().lastActivity)
        assertTrue("\"after\":\"more-requests\"" in requests[1], requests[1])
    }

    @Test fun `Fetch the CL's older review request events when GitHub sends only the newest 100`() = runBlocking<Unit> {
        val reviewedAt = "2026-12-02T00:00:00Z"
        val askedAgainAt = "2026-12-03T00:00:00Z"
        val cl = pullRequest(
            number = 7, title = "Add a gear", author = sam, openedAt = "2026-12-01T00:00:00Z",
            myReview = review(at = reviewedAt, onCommit = "first-commit"),
            reviewRequests = firstPage(nextCursor = null, requested(rin.login)),
            requestEvents = newestPage(olderCursor = "older-events", requestEvent("kai-reviewer", "2026-12-04T00:00:00Z")),
        )
        answers += searchPage(found = 1, hasNextPage = false, endCursor = null, cl)
        answers += """{"data":{"node":{"__typename":"PullRequest","timelineItems":${newestPage(olderCursor = null, requestEvent(rin.login, askedAgainAt))}}}}"""

        val list = github.listChangeLists(rin, page = null).changeLists

        assertEquals(Activity(ActivityKind.REVIEW_REQUESTED, askedAgainAt), list.single().lastActivity)
        assertTrue("\"before\":\"older-events\"" in requests[1], requests[1])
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

    private val rin = UserTokens(userId = 42, login = "rin-reviewer", accessToken = "ghu_rin", accessExpiresAt = 0, refreshToken = "ghr_rin", refreshExpiresAt = 0)
    private val sam = Person(username = "sam-author", name = "Sam Ortega", avatarUrl = "https://avatars.example/sam.png")

    /**
     * A pull request in acme/widgets with one commit ("first-commit") from before it was opened.
     * By default the user hasn't reviewed it, and it has no review requests or threads.
     */
    private fun pullRequest(
        number: Int,
        title: String,
        author: Person,
        openedAt: String,
        additions: Int = 1,
        deletions: Int = 1,
        changedFiles: Int = 1,
        myReview: String? = null,
        reviewRequests: String = firstPage(nextCursor = null),
        requestEvents: String = newestPage(olderCursor = null),
        reviewThreads: String = newestPage(olderCursor = null),
    ) = """
        {"__typename":"PullRequest","id":"pr-$number","number":$number,"title":"$title","createdAt":"$openedAt",
         "additions":$additions,"deletions":$deletions,"changedFiles":$changedFiles,
         "repository":{"name":"widgets","owner":{"__typename":"Organization","login":"acme"}},
         "author":{"__typename":"User","login":"${author.username}","avatarUrl":"${author.avatarUrl}","name":"${author.name}"},
         "myReviews":{"nodes":[${myReview.orEmpty()}]},
         "commits":{"nodes":[{"commit":{"oid":"first-commit","committedDate":"2026-11-30T00:00:00Z"}}]},
         "reviewRequests":$reviewRequests,
         "requestEvents":$requestEvents,
         "reviewThreads":$reviewThreads}
    """

    private fun review(at: String, onCommit: String) = """{"submittedAt":"$at","commit":{"oid":"$onCommit"}}"""

    /** A page of a list read from the start, as reviewRequests is. */
    private fun firstPage(nextCursor: String?, vararg nodes: String) =
        """{"pageInfo":{"hasNextPage":${nextCursor != null},"endCursor":${nextCursor?.let { "\"$it\"" }}},"nodes":[${nodes.joinToString()}]}"""

    /** A page of a list read from the end (newest first), as threads, comments and timeline events are. */
    private fun newestPage(olderCursor: String?, vararg nodes: String) =
        """{"pageInfo":{"hasPreviousPage":${olderCursor != null},"startCursor":${olderCursor?.let { "\"$it\"" }}},"nodes":[${nodes.joinToString()}]}"""

    private fun requested(login: String) =
        """{"__typename":"ReviewRequest","requestedReviewer":{"__typename":"User","login":"$login"}}"""

    private fun requestEvent(login: String, at: String) =
        """{"__typename":"ReviewRequestedEvent","createdAt":"$at","requestedReviewer":{"__typename":"User","login":"$login"}}"""

    private fun comment(author: String, at: String) =
        """{"__typename":"PullRequestReviewComment","author":{"__typename":"User","login":"$author"},"createdAt":"$at"}"""

    /** A thread whose first comment is by [startedBy]; [newest] are its newest comments as GitHub sends them with the CL. */
    private fun thread(id: String, startedBy: String, vararg newest: String, olderCursor: String? = null) =
        """{"__typename":"PullRequestReviewThread","id":"$id","first":{"nodes":[{"author":{"__typename":"User","login":"$startedBy"}}]},
            "latest":${newestPage(olderCursor, *newest)}}"""
}

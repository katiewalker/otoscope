package otoscope

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import otoscope.GitHubJson.comment
import otoscope.GitHubJson.firstPage
import otoscope.GitHubJson.newestPage
import otoscope.GitHubJson.pullRequest
import otoscope.GitHubJson.requestEvent
import otoscope.GitHubJson.requested
import otoscope.GitHubJson.review
import otoscope.GitHubJson.searchPage
import otoscope.GitHubJson.thread
import otoscope.api.model.Activity
import otoscope.api.model.ActivityKind
import otoscope.api.model.ChangeListRef
import otoscope.api.model.ChangeListSummary
import otoscope.api.model.Person
import otoscope.api.model.ReasonForShowing

class GitHubApiTest {
    @Test
    fun `Send the user's token to GitHub, and return who GitHub says they are`() =
        runBlocking<Unit> {
            answers +=
                """{"data":{"viewer":{"databaseId":42,"login":"rin-reviewer","name":"Rin Reviewer","avatarUrl":"https://avatars.example/rin.png"}}}"""

            val viewer = github.viewer(accessToken = "ghu_rin")

            assertEquals("Bearer ghu_rin", authorization)
            assertEquals(
                GitHubApi.Viewer(
                    42,
                    Person(
                        username = "rin-reviewer",
                        name = "Rin Reviewer",
                        avatarUrl = "https://avatars.example/rin.png",
                    ),
                ),
                viewer,
            )
        }

    @Test
    fun `Throw NotSignedIn when GitHub rejects the token`() {
        status = HttpStatusCode.Unauthorized
        answers += """{"message":"Bad credentials"}"""

        val error = runCatching { runBlocking { github.viewer("ghu_revoked") } }.exceptionOrNull()

        assertIs<NotSignedIn>(error)
    }

    @Test
    fun `Fail the call when GitHub answers with GraphQL errors`() {
        answers += """{"data":null,"errors":[{"message":"Something went wrong"}]}"""

        val e = runCatching { runBlocking { github.viewer("ghu_rin") } }.exceptionOrNull()

        assertIs<IllegalStateException>(e)
        assertEquals("GitHub GraphQL errors: Something went wrong", e.message)
    }

    @Test
    fun `Turn each pull request on a search page into the user's facts about it`() =
        runBlocking<Unit> {
            val samsCl =
                pullRequest(
                    number = 7,
                    title = "Add a gear",
                    author = sam,
                    openedAt = "2026-12-01T00:00:00Z",
                    additions = 10,
                    deletions = 2,
                    changedFiles = 3,
                )
            val rinsOwnCl =
                pullRequest(
                    number = 8,
                    title = "Fix a cog",
                    author = sam.copy(username = rin.login),
                    openedAt = "2026-12-02T00:00:00Z",
                )
            answers +=
                searchPage(found = 2, hasNextPage = false, endCursor = null, samsCl, rinsOwnCl)

            val page = github.listChangeLists(rin, resumeToken = null)

            val samsSummary =
                ChangeListSummary(
                    changeList = ChangeListRef("acme", "widgets", 7),
                    title = "Add a gear",
                    author = sam,
                    reason = ReasonForShowing.NOT_REVIEWED_YET,
                    lastActivity = Activity(ActivityKind.OPENED, "2026-12-01T00:00:00Z"),
                    additions = 10,
                    deletions = 2,
                    changedFiles = 3,
                )
            assertEquals(listOf(7, 8), page.changeLists.map { it.ref.changeListNumber })
            assertEquals(samsSummary, page.changeLists[0].toSummary())
            assertEquals(listOf(false, true), page.changeLists.map { it.userIsAuthor })
        }

    @Test
    fun `Return the CL's facts and description`() =
        runBlocking<Unit> {
            val pr =
                pullRequest(
                    number = 7,
                    title = "Add a gear",
                    author = sam,
                    openedAt = "2026-12-01T00:00:00Z",
                )
            answers +=
                """{"data":{"repository":{"pullRequest":${pr.trimEnd().dropLast(1)},"bodyHTML":"<p>Adds a gear.</p>"}}}}"""

            val cl = github.getChangeList(rin, ChangeListRef("acme", "widgets", 7))

            assertEquals("<p>Adds a gear.</p>", cl.descriptionHtml)
            assertEquals(ChangeListRef("acme", "widgets", 7), cl.facts.ref)
            assertEquals("Add a gear", cl.facts.title)
            assertEquals(sam, cl.facts.author)
        }

    @Test
    fun `Throw NotFound when GitHub can't find the CL or the user can't see it`() {
        // GitHub's answer for a repo that doesn't exist or that the user can't see.
        answers +=
            """{"data":{"repository":null},"errors":[{"type":"NOT_FOUND","path":["repository"],"message":"Could not resolve to a Repository with the name 'acme/secret'."}]}"""

        val error = runCatching {
            runBlocking { github.getChangeList(rin, ChangeListRef("acme", "secret", 7)) }
        }
            .exceptionOrNull()

        assertIs<NotFound>(error)
    }

    @Test
    fun `Pass GitHub's cursor back and forth as the resume token`() =
        runBlocking<Unit> {
            answers += searchPage(found = 60, hasNextPage = true, endCursor = "cursor-after-50")
            answers += searchPage(found = 60, hasNextPage = false, endCursor = "cursor-after-60")

            val first = github.listChangeLists(rin, resumeToken = null)
            val second = github.listChangeLists(rin, resumeToken = first.resumeToken)

            assertEquals("cursor-after-50", first.resumeToken)
            assertTrue("\"after\":\"cursor-after-50\"" in requests[1], requests[1])
            assertEquals(null, second.resumeToken)
        }

    @Test
    fun `Flag when GitHub finds more CLs than its search returns`() =
        runBlocking<Unit> {
            val oneMoreThanSearchReturns = 1001
            answers +=
                searchPage(
                    found = oneMoreThanSearchReturns,
                    hasNextPage = true,
                    endCursor = "cursor-after-50",
                )

            val page = github.listChangeLists(rin, resumeToken = null)

            assertTrue(page.searchLimitReached)
        }

    @Test
    fun `Fetch the CL's older threads when GitHub sends only the newest 100`() =
        runBlocking<Unit> {
            val reviewedAt = "2026-12-02T00:00:00Z"
            val samRepliedAt = "2026-12-03T00:00:00Z"
            val cl =
                pullRequest(
                    number = 7,
                    title = "Add a gear",
                    author = sam,
                    openedAt = "2026-12-01T00:00:00Z",
                    myReview = review(at = reviewedAt, onCommit = "first-commit"),
                    reviewThreads = newestPage(olderCursor = "older-threads"),
                )
            answers += searchPage(found = 1, hasNextPage = false, endCursor = null, cl)
            answers +=
                """{"data":{"node":{"__typename":"PullRequest","reviewThreads":${newestPage(olderCursor = null,
            thread(id = "rins-thread", startedBy = rin.login, comment(rin.login, reviewedAt), comment(sam.username, samRepliedAt)),)}}}}"""

            val list =
                github.listChangeLists(rin, resumeToken = null).changeLists.map { it.toSummary() }

            assertEquals(Activity(ActivityKind.REPLIED, samRepliedAt), list.single().lastActivity)
            assertTrue("\"before\":\"older-threads\"" in requests[1], requests[1])
        }

    @Test
    fun `Fetch a thread's older comments when GitHub sends only the newest 100`() =
        runBlocking<Unit> {
            val reviewedAt = "2026-12-02T00:00:00Z"
            val samRepliedAt = "2026-12-03T00:00:00Z"
            val cl =
                pullRequest(
                    number = 7,
                    title = "Add a gear",
                    author = sam,
                    openedAt = "2026-12-01T00:00:00Z",
                    myReview = review(at = reviewedAt, onCommit = "first-commit"),
                    reviewThreads =
                        newestPage(
                            olderCursor = null,
                            thread(
                                id = "rins-thread",
                                startedBy = rin.login,
                                comment(rin.login, "2026-12-04T00:00:00Z"),
                                olderCursor = "older-comments",
                            ),
                        ),
                )
            answers += searchPage(found = 1, hasNextPage = false, endCursor = null, cl)
            answers +=
                """{"data":{"node":{"__typename":"PullRequestReviewThread","comments":${newestPage(olderCursor = null, comment(sam.username, samRepliedAt))}}}}"""

            val list =
                github.listChangeLists(rin, resumeToken = null).changeLists.map { it.toSummary() }

            assertEquals(Activity(ActivityKind.REPLIED, samRepliedAt), list.single().lastActivity)
            assertTrue(
                "\"id\":\"rins-thread\"" in requests[1] &&
                    "\"before\":\"older-comments\"" in requests[1],
                requests[1],
            )
        }

    @Test
    fun `Fetch the rest of the CL's review requests when there are more than 100`() =
        runBlocking<Unit> {
            val reviewedAt = "2026-12-02T00:00:00Z"
            val askedAgainAt = "2026-12-03T00:00:00Z"
            val cl =
                pullRequest(
                    number = 7,
                    title = "Add a gear",
                    author = sam,
                    openedAt = "2026-12-01T00:00:00Z",
                    myReview = review(at = reviewedAt, onCommit = "first-commit"),
                    reviewRequests =
                        firstPage(nextCursor = "more-requests", requested("kai-reviewer")),
                    reviewRequestedEvents =
                        newestPage(olderCursor = null, requestEvent(rin.login, askedAgainAt)),
                )
            answers += searchPage(found = 1, hasNextPage = false, endCursor = null, cl)
            answers +=
                """{"data":{"node":{"__typename":"PullRequest","reviewRequests":${firstPage(nextCursor = null, requested(rin.login))}}}}"""

            val list =
                github.listChangeLists(rin, resumeToken = null).changeLists.map { it.toSummary() }

            assertEquals(
                Activity(ActivityKind.REVIEW_REQUESTED, askedAgainAt),
                list.single().lastActivity,
            )
            assertTrue("\"after\":\"more-requests\"" in requests[1], requests[1])
        }

    @Test
    fun `Fetch the CL's older review request events when GitHub sends only the newest 100`() =
        runBlocking<Unit> {
            val reviewedAt = "2026-12-02T00:00:00Z"
            val askedAgainAt = "2026-12-03T00:00:00Z"
            val cl =
                pullRequest(
                    number = 7,
                    title = "Add a gear",
                    author = sam,
                    openedAt = "2026-12-01T00:00:00Z",
                    myReview = review(at = reviewedAt, onCommit = "first-commit"),
                    reviewRequests = firstPage(nextCursor = null, requested(rin.login)),
                    reviewRequestedEvents =
                        newestPage(
                            olderCursor = "older-events",
                            requestEvent("kai-reviewer", "2026-12-04T00:00:00Z"),
                        ),
                )
            answers += searchPage(found = 1, hasNextPage = false, endCursor = null, cl)
            answers +=
                """{"data":{"node":{"__typename":"PullRequest","timelineItems":${newestPage(olderCursor = null, requestEvent(rin.login, askedAgainAt))}}}}"""

            val list =
                github.listChangeLists(rin, resumeToken = null).changeLists.map { it.toSummary() }

            assertEquals(
                Activity(ActivityKind.REVIEW_REQUESTED, askedAgainAt),
                list.single().lastActivity,
            )
            assertTrue("\"before\":\"older-events\"" in requests[1], requests[1])
        }

    // A fake GitHub GraphQL endpoint: tests queue its answers, one per request.

    private var status = HttpStatusCode.OK
    private val answers = ArrayDeque<String>()
    private var authorization: String? = null
    private val requests = mutableListOf<String>()

    private val github =
        GitHubApi(
            HttpClient(
                MockEngine { req ->
                    authorization = req.headers[HttpHeaders.Authorization]
                    requests += req.body.toByteArray().decodeToString()
                    respond(
                        answers.removeFirst(),
                        status,
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            )
        )

    private val rin =
        UserTokens(
            userId = 42,
            login = "rin-reviewer",
            accessToken = "ghu_rin",
            accessExpiresAt = 0,
            refreshToken = "ghr_rin",
            refreshExpiresAt = 0,
        )
    private val sam =
        Person(
            username = "sam-author",
            name = "Sam Ortega",
            avatarUrl = "https://avatars.example/sam.png",
        )
}

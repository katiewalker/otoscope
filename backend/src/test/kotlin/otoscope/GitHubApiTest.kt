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
import kotlin.test.assertFalse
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
import otoscope.api.model.ReasonForShowing
import otoscope.types.ChangeListId
import otoscope.types.GitHubUser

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
                    GitHubUser(
                        login = "rin-reviewer",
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
                    author = sam.copy(login = rin.login),
                    openedAt = "2026-12-02T00:00:00Z",
                )
            answers +=
                searchPage(found = 2, hasNextPage = false, endCursor = null, samsCl, rinsOwnCl)

            val page = github.listChangeLists(rin, resumeToken = null)

            val samsSummary =
                ChangeListSummary(
                    changeList = ChangeListRef("acme", "widgets", 7),
                    title = "Add a gear",
                    author = sam.toPerson(),
                    reason = ReasonForShowing.NOT_REVIEWED_YET,
                    lastActivity = Activity(ActivityKind.OPENED, "2026-12-01T00:00:00Z"),
                    additions = 10,
                    deletions = 2,
                    changedFiles = 3,
                )
            assertEquals(listOf(7, 8), page.changeLists.map { it.about.id.number })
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
                """{"data":{"repository":{"pullRequest":${pr.trimEnd().dropLast(1)},"bodyHTML":"<p>Adds a gear.</p>","reviewRequests":${firstPage(nextCursor = null)}}}}}"""

            val cl = github.getChangeList(rin, ChangeListId("acme", "widgets", 7))

            assertEquals("<p>Adds a gear.</p>", cl.descriptionHtml)
            assertEquals(ChangeListId("acme", "widgets", 7), cl.facts.about.id)
            assertEquals("Add a gear", cl.facts.about.title)
            assertEquals(sam, cl.facts.about.author)
        }

    @Test
    fun `Throw NotFound when GitHub can't find the CL or the user can't see it`() {
        // GitHub's answer for a repo that doesn't exist or that the user can't see.
        answers +=
            """{"data":{"repository":null},"errors":[{"type":"NOT_FOUND","path":["repository"],"message":"Could not resolve to a Repository with the name 'acme/secret'."}]}"""

        val result = runCatching {
            runBlocking { github.getChangeList(rin, ChangeListId("acme", "secret", 7)) }
        }

        assertIs<NotFound>(result.exceptionOrNull())
    }

    @Test
    fun `Read all of a CL's review requests to see if the user is asked to review it again`() =
        runBlocking<Unit> {
            val askedAgainAt = "2026-12-03T00:00:00Z"
            val pr =
                pullRequest(
                    number = 7,
                    title = "Add a gear",
                    author = sam,
                    openedAt = "2026-12-01T00:00:00Z",
                    myReview = review(at = "2026-12-02T00:00:00Z", onCommit = "first-commit"),
                    reviewRequestedEvents =
                        newestPage(olderCursor = null, requestEvent(rin.login, askedAgainAt)),
                )
            val firstRequests = firstPage(nextCursor = "more-requests", requested("kai-reviewer"))
            answers +=
                """{"data":{"repository":{"pullRequest":${pr.trimEnd().dropLast(1)},"bodyHTML":"","reviewRequests":$firstRequests}}}}"""
            answers +=
                """{"data":{"node":{"__typename":"PullRequest","reviewRequests":${firstPage(nextCursor = null, requested(rin.login))}}}}"""

            val cl = github.getChangeList(rin, ChangeListId("acme", "widgets", 7))

            assertEquals(
                Activity(ActivityKind.REVIEW_REQUESTED, askedAgainAt),
                cl.facts.toSummary().lastActivity,
            )
            assertTrue(""""after":"more-requests"""" in requests[1], requests[1])
        }

    @Test
    fun `List the CLs the user is asked to review, then the others, a page at a time`() =
        runBlocking<Unit> {
            val asked1 = pullRequest(1, "Asked first", sam, openedAt = "2026-12-01T00:00:00Z")
            val asked2 = pullRequest(2, "Asked later", sam, openedAt = "2026-12-02T00:00:00Z")
            val other = pullRequest(3, "Reviewed before", sam, openedAt = "2026-12-03T00:00:00Z")
            answers +=
                searchPage(found = 2, hasNextPage = true, endCursor = "after-asked-1", asked1)
            answers +=
                searchPage(found = 2, hasNextPage = false, endCursor = "after-asked-2", asked2)
            answers += searchPage(found = 1, hasNextPage = false, endCursor = "after-other", other)

            val first = github.listChangeLists(rin, resumeToken = null)
            val second = github.listChangeLists(rin, resumeToken = first.resumeToken)
            val third = github.listChangeLists(rin, resumeToken = second.resumeToken)

            assertEquals(
                listOf(listOf(1), listOf(2), listOf(3)),
                listOf(first, second, third).map { page ->
                    page.changeLists.map { it.about.id.number }
                },
            )
            assertEquals(
                listOf(true, true, false),
                requests.map { userRequested in it && "-$userRequested" !in it },
            )
            assertTrue(""""after":"after-asked-1"""" in requests[1], requests[1])
            assertFalse("\"after\"" in requests[2], requests[2])
            assertEquals(null, third.resumeToken)
        }

    @Test
    fun `Go straight on to the other CLs when the user isn't asked to review any`() =
        runBlocking<Unit> {
            val other = pullRequest(3, "Reviewed before", sam, openedAt = "2026-12-03T00:00:00Z")
            answers += searchPage(found = 0, hasNextPage = false, endCursor = null)
            answers += searchPage(found = 1, hasNextPage = false, endCursor = null, other)

            val page = github.listChangeLists(rin, resumeToken = null)

            assertEquals(listOf(3), page.changeLists.map { it.about.id.number })
            assertEquals(null, page.resumeToken)
        }

    @Test
    fun `Treat a request event as a fresh ask only for CLs the user is still asked to review`() =
        runBlocking<Unit> {
            val reviewedAt = "2026-12-02T00:00:00Z"
            val requestedBeforeBeingRemovedAt = "2026-12-03T00:00:00Z"
            val other =
                pullRequest(
                    number = 3,
                    title = "Request withdrawn",
                    author = sam,
                    openedAt = "2026-12-01T00:00:00Z",
                    myReview = review(at = reviewedAt, onCommit = "first-commit"),
                    reviewRequestedEvents =
                        newestPage(
                            olderCursor = null,
                            requestEvent(rin.login, requestedBeforeBeingRemovedAt),
                        ),
                )
            answers += searchPage(found = 0, hasNextPage = false, endCursor = null)
            answers += searchPage(found = 1, hasNextPage = false, endCursor = null, other)

            val page = github.listChangeLists(rin, resumeToken = null)

            assertFalse(page.changeLists.single().isWaitingOnUser())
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
            thread(id = "rins-thread", startedBy = rin.login, comment(rin.login, reviewedAt), comment(sam.login, samRepliedAt)),)}}}}"""

            val list =
                github.listChangeLists(rin, resumeToken = null).changeLists.map { it.toSummary() }

            assertEquals(Activity(ActivityKind.REPLIED, samRepliedAt), list.single().lastActivity)
            assertTrue(""""before":"older-threads"""" in requests[1], requests[1])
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
                """{"data":{"node":{"__typename":"PullRequestReviewThread","comments":${newestPage(olderCursor = null, comment(sam.login, samRepliedAt))}}}}"""

            val list =
                github.listChangeLists(rin, resumeToken = null).changeLists.map { it.toSummary() }

            assertEquals(Activity(ActivityKind.REPLIED, samRepliedAt), list.single().lastActivity)
            assertTrue(
                """"id":"rins-thread"""" in requests[1] &&
                    """"before":"older-comments"""" in requests[1],
                requests[1],
            )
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
            assertTrue(""""before":"older-events"""" in requests[1], requests[1])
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
                },
            ),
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
        GitHubUser(
            login = "sam-author",
            name = "Sam Ortega",
            avatarUrl = "https://avatars.example/sam.png",
        )

    // How the first GitHub search, for CLs the user is directly asked to review, picks them out.
    private val userRequested = "user-review-requested:@me"
}

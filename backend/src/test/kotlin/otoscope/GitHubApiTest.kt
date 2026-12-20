package otoscope

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import otoscope.GitHubJson.branchCommit
import otoscope.GitHubJson.branchPage
import otoscope.GitHubJson.pullRequest
import otoscope.GitHubJson.repositoryPullRequest
import otoscope.GitHubJson.review
import otoscope.GitHubJson.reviewBy
import otoscope.GitHubJson.reviewPage
import otoscope.GitHubJson.searchPage
import otoscope.api.model.Activity
import otoscope.api.model.ActivityKind
import otoscope.api.model.ChangeListRef
import otoscope.api.model.ChangeListSummary
import otoscope.api.model.ReasonForShowing
import otoscope.types.ChangeListBranch
import otoscope.types.ChangeListCommit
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
    fun `Return the repo's full name when GitHub shows it to the user`() =
        runBlocking<Unit> {
            answers += """{"data":{"repository":{"nameWithOwner":"acme/widgets"}}}"""

            val fullName =
                github.fetchRepositoryFullName("ghu_rin", owner = "acme", repo = "Widgets")

            assertEquals("Bearer ghu_rin", authorization)
            assertEquals("acme/widgets", fullName)
        }

    @Test
    fun `Return no name for a repo GitHub hides from the user`() =
        runBlocking<Unit> {
            answers +=
                """{"data":{"repository":null},"errors":[{"type":"NOT_FOUND","path":["repository"],"message":"Could not resolve to a Repository."}]}"""

            val fullName =
                github.fetchRepositoryFullName("ghu_rin", owner = "acme", repo = "private")

            assertNull(fullName)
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
                ) {
                    additions = 10
                    deletions = 2
                    changedFiles = 3
                }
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
            assertEquals(listOf(7, 8), page.changeLists.map { it.id.number })
            assertEquals(samsSummary, page.changeLists[0].toSummary())
            assertEquals(listOf(false, true), page.changeLists.map { it.userIsAuthor })
        }

    @Test
    fun `Return the CL's facts and description`() =
        runBlocking<Unit> {
            val pullRequest =
                pullRequest(
                    number = 7,
                    title = "Add a gear",
                    author = sam,
                    openedAt = "2026-12-01T00:00:00Z",
                ) {
                    bodyHtml = "<p>Adds a gear.</p>"
                }
            answers += repositoryPullRequest(pullRequest)

            val details = github.fetchChangeList(rin, ChangeListId("acme", "widgets", 7))

            assertEquals("<p>Adds a gear.</p>", details?.descriptionHtml)
            assertEquals(ChangeListId("acme", "widgets", 7), details?.facts?.id)
            assertEquals("Add a gear", details?.facts?.title)
            assertEquals(sam, details?.facts?.author)
        }

    @Test
    fun `List the CL's commits oldest first, with merges marked and each commit's own time`() =
        runBlocking<Unit> {
            answers +=
                branchPage(
                    baseBranchName = "main",
                    baseBranchTip = "tip_of_main",
                    headCommit = "merge_of_main",
                    lastReviewedCommit = null,
                    hasNextPage = false,
                    endCursor = null,
                    branchCommit("first_commit", "Add a gear", "2026-12-01T01:00:00Z", sam),
                    branchCommit(
                        "merge_of_main",
                        "Merge main",
                        "2026-12-02T01:00:00Z",
                        sam,
                        parentCount = 2,
                    ),
                )

            val branch = github.fetchChangeListBranch(rin, ChangeListId("acme", "widgets", 7))

            assertEquals(
                ChangeListBranch(
                    baseBranchName = "main",
                    baseBranchTip = "tip_of_main",
                    headCommit = "merge_of_main",
                    commits =
                        listOf(
                            ChangeListCommit(
                                "first_commit",
                                isMerge = false,
                                headline = "Add a gear",
                                author =
                                    GitHubUser(
                                        "sam-author",
                                        "Sam Ortega",
                                        "https://avatars.example/sam-author.png",
                                    ),
                                madeAt = Instant.parse("2026-12-01T01:00:00Z"),
                            ),
                            ChangeListCommit(
                                "merge_of_main",
                                isMerge = true,
                                headline = "Merge main",
                                author =
                                    GitHubUser(
                                        "sam-author",
                                        "Sam Ortega",
                                        "https://avatars.example/sam-author.png",
                                    ),
                                madeAt = Instant.parse("2026-12-02T01:00:00Z"),
                            ),
                        ),
                    lastReviewedCommit = null,
                ),
                branch,
            )
        }

    @Test
    fun `Take the commit of the user's latest review, and read commits on until the last page`() =
        runBlocking<Unit> {
            answers +=
                branchPage(
                    "main",
                    "tip",
                    "second_commit",
                    "first_commit",
                    true,
                    "after_first",
                    branchCommit("first_commit", "One", "2026-12-01T00:00:00Z", sam),
                )
            answers +=
                branchPage(
                    "main",
                    "tip",
                    "second_commit",
                    "first_commit",
                    false,
                    "after_second",
                    branchCommit("second_commit", "Two", "2026-12-02T00:00:00Z", sam),
                )

            val branch = github.fetchChangeListBranch(rin, ChangeListId("acme", "widgets", 7))

            assertEquals(listOf("first_commit", "second_commit"), branch?.commits?.map { it.id })
            assertEquals("first_commit", branch?.lastReviewedCommit)
            assertTrue(""""cursor":"after_first"""" in requests[1], requests[1])
        }

    @Test
    fun `Show a commit whose author has no GitHub account by the name in the commit`() =
        runBlocking<Unit> {
            answers +=
                branchPage(
                    "main",
                    "tip",
                    "unlinked_commit",
                    null,
                    false,
                    null,
                    branchCommit(
                        "unlinked_commit",
                        "Fix",
                        "2026-12-01T00:00:00Z",
                        author = null,
                        authorName = "Pat Unlinked",
                    ),
                )

            val branch = github.fetchChangeListBranch(rin, ChangeListId("acme", "widgets", 7))

            assertEquals(
                GitHubUser("Pat Unlinked", "Pat Unlinked", "https://avatars.example/unlinked.png"),
                branch?.commits?.single()?.author,
            )
        }

    @Test
    fun `Return no commits when GitHub can't find the CL or the user can't see it`() =
        runBlocking<Unit> {
            answers +=
                """{"data":{"repository":null},"errors":[{"type":"NOT_FOUND","path":["repository"],"message":"Could not resolve to a Repository with the name 'acme/secret'."}]}"""

            val branch = github.fetchChangeListBranch(rin, ChangeListId("acme", "secret", 7))

            assertNull(branch)
        }

    @Test
    fun `Return no CL when GitHub can't find it or the user can't see it`() =
        runBlocking<Unit> {
            // GitHub's answer for a repo that doesn't exist or that the user can't see.
            answers +=
                """{"data":{"repository":null},"errors":[{"type":"NOT_FOUND","path":["repository"],"message":"Could not resolve to a Repository with the name 'acme/secret'."}]}"""

            val details = github.fetchChangeList(rin, ChangeListId("acme", "secret", 7))

            assertNull(details)
        }

    @Test
    fun `Treat a CL opened by its address as asked for again when GitHub says the user is asked`() =
        runBlocking<Unit> {
            val changedAt = "2026-12-03T00:00:00Z"
            val pullRequest =
                pullRequest(
                    number = 7,
                    title = "Add a gear",
                    author = sam,
                    openedAt = "2026-12-01T00:00:00Z",
                ) {
                    updatedAt = changedAt
                    userReview = review(at = "2026-12-02T00:00:00Z")
                    reviewRequested = true
                    bodyHtml = ""
                }
            answers += repositoryPullRequest(pullRequest)

            val details = github.fetchChangeList(rin, ChangeListId("acme", "widgets", 7))

            assertEquals(
                Activity(ActivityKind.REVIEW_REQUESTED, changedAt),
                details?.facts?.toSummary()?.lastActivity,
            )
        }

    @Test
    fun `List the CLs the user is asked to review or has reviewed, a page at a time`() =
        runBlocking<Unit> {
            val newer = pullRequest(1, "Changed later", sam, openedAt = "2026-12-02T00:00:00Z")
            val older = pullRequest(2, "Changed first", sam, openedAt = "2026-12-01T00:00:00Z")
            answers += searchPage(found = 2, hasNextPage = true, endCursor = "after-newer", newer)
            answers += searchPage(found = 2, hasNextPage = false, endCursor = "after-older", older)

            val first = github.listChangeLists(rin, resumeToken = null)
            val second = github.listChangeLists(rin, resumeToken = first.resumeToken)

            assertEquals(
                listOf(listOf(1), listOf(2)),
                listOf(first, second).map { page ->
                    page.changeLists.map { it.id.number }
                },
            )
            assertTrue(
                """(user-review-requested:@me OR reviewed-by:@me)""" in requests[0],
                requests[0],
            )
            assertFalse("\"cursor\"" in requests[0], requests[0])
            assertTrue(""""cursor":"after-newer"""" in requests[1], requests[1])
            assertEquals(null, second.resumeToken)
        }

    @Test
    fun `Treat a reviewed CL as asked for again only while GitHub says the user is asked`() =
        runBlocking<Unit> {
            val reviewedAt = "2026-12-02T00:00:00Z"
            val changedAt = "2026-12-03T00:00:00Z"
            val askedAgain =
                pullRequest(
                    number = 1,
                    title = "Asked again",
                    author = sam,
                    openedAt = "2026-12-01T00:00:00Z",
                ) {
                    updatedAt = changedAt
                    userReview = review(at = reviewedAt)
                    reviewRequested = true
                }
            val notAsked =
                pullRequest(
                    number = 2,
                    title = "Not asked",
                    author = sam,
                    openedAt = "2026-12-01T00:00:00Z",
                ) {
                    updatedAt = changedAt
                    userReview = review(at = reviewedAt)
                }
            answers +=
                searchPage(found = 2, hasNextPage = false, endCursor = null, askedAgain, notAsked)

            val page = github.listChangeLists(rin, resumeToken = null)

            assertEquals(
                Activity(ActivityKind.REVIEW_REQUESTED, changedAt),
                page.changeLists[0].toSummary().lastActivity,
            )
            assertFalse(page.changeLists[1].isWaitingOnUser())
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
    fun `Show the author's reply to the user's review, since GitHub lists it among the CL's reviews`() =
        runBlocking<Unit> {
            val reviewedAt = "2026-12-02T00:00:00Z"
            val samRepliedAt = "2026-12-03T00:00:00Z"
            val pullRequest =
                pullRequest(
                    number = 7,
                    title = "Add a gear",
                    author = sam,
                    openedAt = "2026-12-01T00:00:00Z",
                ) {
                    userReview = review(at = reviewedAt)
                    recentReviews =
                        reviewPage(
                            earlierCursor = "earlier-reviews",
                            reviewBy(rin.login, reviewedAt),
                            reviewBy(sam.login, samRepliedAt),
                        )
                }
            answers += searchPage(found = 1, hasNextPage = false, endCursor = null, pullRequest)

            val list =
                github.listChangeLists(rin, resumeToken = null).changeLists.map { it.toSummary() }

            assertEquals(Activity(ActivityKind.REPLIED, samRepliedAt), list.single().lastActivity)
            assertEquals(1, requests.size, "Reviews before the user's needn't be fetched")
        }

    @Test
    fun `Stop fetching earlier reviews at the user's review when the author hasn't replied since`() =
        runBlocking<Unit> {
            val reviewedAt = "2026-12-02T00:00:00Z"
            val pullRequest =
                pullRequest(
                    number = 7,
                    title = "Add a gear",
                    author = sam,
                    openedAt = "2026-12-01T00:00:00Z",
                ) {
                    userReview = review(at = reviewedAt)
                    recentReviews =
                        reviewPage(
                            earlierCursor = "earlier-reviews",
                            reviewBy(rin.login, reviewedAt),
                            reviewBy("kim-reviewer", "2026-12-04T00:00:00Z"),
                        )
                }
            answers += searchPage(found = 1, hasNextPage = false, endCursor = null, pullRequest)

            val changeLists = github.listChangeLists(rin, resumeToken = null).changeLists

            assertNull(changeLists.single().authorCommentedAt)
            assertEquals(1, requests.size, "Reviews before the user's needn't be fetched")
        }

    @Test
    fun `Fetch earlier reviews to find the author's reply when the latest 100 all came after it`() =
        runBlocking<Unit> {
            val reviewedAt = "2026-12-02T00:00:00Z"
            val samRepliedAt = "2026-12-03T00:00:00Z"
            val pullRequest =
                pullRequest(
                    number = 7,
                    title = "Add a gear",
                    author = sam,
                    openedAt = "2026-12-01T00:00:00Z",
                ) {
                    userReview = review(at = reviewedAt)
                    // Stands in for 100 reviews by someone else, all after Sam's reply.
                    recentReviews =
                        reviewPage(
                            earlierCursor = "earlier-reviews",
                            reviewBy("kim-reviewer", "2026-12-04T00:00:00Z"),
                        )
                }
            answers += searchPage(found = 1, hasNextPage = false, endCursor = null, pullRequest)
            answers +=
                """{"data":{"node":{"__typename":"PullRequest","reviews":${reviewPage(earlierCursor = null, reviewBy(rin.login, reviewedAt), reviewBy(sam.login, samRepliedAt))}}}}"""

            val list =
                github.listChangeLists(rin, resumeToken = null).changeLists.map { it.toSummary() }

            assertEquals(Activity(ActivityKind.REPLIED, samRepliedAt), list.single().lastActivity)
            assertTrue(""""cursor":"earlier-reviews"""" in requests[1], requests[1])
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
}

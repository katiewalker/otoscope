package otoscope.threads

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import otoscope.FakeGitHub
import otoscope.GitHubApi
import otoscope.GitHubJson.reviewComment
import otoscope.GitHubJson.reviewCommentPage
import otoscope.GitHubJson.reviewThread
import otoscope.GitHubJson.reviewThreadPage
import otoscope.UserTokens
import otoscope.markers.ExtraCommentInfo
import otoscope.types.ChangeListId
import otoscope.types.GitHubUser

class ReviewThreadsTest {
    @Test
    fun `Read a thread's position, state and comments as GitHub gives them`() =
        runBlocking<Unit> {
            github.reviewThreadAnswers +=
                reviewThreadPage(
                    hasNextPage = false,
                    endCursor = null,
                    reviewThread(
                        "thread_open",
                        reviewComment("comment_first", sam, "Why a gear?"),
                        reviewComment("comment_reply", rin, "Please explain."),
                        canResolve = false,
                    ),
                )

            val threads = fetchThreads()

            val thread = threads.single()
            assertEquals("thread_open", thread.id)
            assertEquals("src/Gear.kt", thread.path)
            assertEquals("commit_comment_first", thread.writtenOn)
            assertEquals(10, thread.line)
            assertEquals(10, thread.originalLine)
            assertEquals(ReviewThread.Side.NEW, thread.side)
            assertFalse(thread.outdated)
            assertFalse(thread.resolved)
            assertFalse(thread.canResolve)
            assertEquals(listOf("comment_first", "comment_reply"), thread.comments.map { it.id })
            assertEquals(listOf(sam, rin), thread.comments.map { it.author })
            assertEquals("<p>Why a gear?</p>", thread.comments.first().bodyHtml)
        }

    @Test
    fun `Read an outdated thread, which has no current line, and a resolved one`() =
        runBlocking<Unit> {
            github.reviewThreadAnswers +=
                reviewThreadPage(
                    hasNextPage = false,
                    endCursor = null,
                    reviewThread(
                        "thread_outdated",
                        reviewComment("comment_a", sam, "Old line."),
                        outdated = true,
                    ),
                    reviewThread(
                        "thread_resolved",
                        reviewComment("comment_b", sam, "Fixed."),
                        resolved = true,
                    ),
                )

            val threads = fetchThreads()

            val (outdated, resolved) = threads
            assertTrue(outdated.outdated)
            assertNull(outdated.line)
            assertEquals(10, outdated.originalLine)
            assertTrue(resolved.resolved)
            assertFalse(resolved.outdated)
        }

    @Test
    fun `Mark the user's pending comments as drafts and the sent ones as not`() =
        runBlocking<Unit> {
            github.reviewThreadAnswers +=
                reviewThreadPage(
                    hasNextPage = false,
                    endCursor = null,
                    reviewThread(
                        "thread_with_draft",
                        reviewComment("comment_sent", sam, "Sent."),
                        reviewComment("comment_pending", rin, "Not sent.", draft = true),
                    ),
                )

            val comments = fetchThreads().single().comments

            assertEquals(listOf(false, true), comments.map { it.draft })
        }

    @Test
    fun `Read the hidden marker of each comment, and treat a corrupt one as about the whole line`() =
        runBlocking<Unit> {
            val markedBody =
                ExtraCommentInfo(columns = listOf(2, 6), selectedText = "gear").appendTo("Rename")
            val corruptMarkerBody =
                """Rename

<!-- otoscope v1 {"col":[2, -->"""
            github.reviewThreadAnswers +=
                reviewThreadPage(
                    hasNextPage = false,
                    endCursor = null,
                    reviewThread(
                        "thread_with_markers",
                        reviewComment("comment_marked", sam, markedBody),
                        reviewComment("comment_corrupt_marker", rin, corruptMarkerBody),
                        reviewComment("comment_plain", sam, "No marker."),
                    ),
                )

            val comments = fetchThreads().single().comments

            assertEquals(
                ExtraCommentInfo(columns = listOf(2, 6), selectedText = "gear"),
                comments[0].extraInfo,
            )
            assertEquals(ExtraCommentInfo(), comments[1].extraInfo)
            assertEquals(ExtraCommentInfo(), comments[2].extraInfo)
        }

    @Test
    fun `Read every page of threads, using each page's cursor to ask for the next`() =
        runBlocking<Unit> {
            github.reviewThreadAnswers +=
                reviewThreadPage(
                    hasNextPage = true,
                    endCursor = "cursor_after_first_page",
                    reviewThread("thread_on_page_1", reviewComment("comment_1", sam, "One.")),
                )
            github.reviewThreadAnswers +=
                reviewThreadPage(
                    hasNextPage = false,
                    endCursor = null,
                    reviewThread("thread_on_page_2", reviewComment("comment_2", sam, "Two.")),
                )

            val threads = fetchThreads()

            assertEquals(listOf("thread_on_page_1", "thread_on_page_2"), threads.map { it.id })
            assertTrue("cursor_after_first_page" in github.graphqlRequests.last())
        }

    @Test
    fun `Read every page of a thread's comments`() =
        runBlocking<Unit> {
            github.reviewThreadAnswers +=
                reviewThreadPage(
                    hasNextPage = false,
                    endCursor = null,
                    reviewThread(
                        "thread_with_many_comments",
                        reviewComment("comment_1", sam, "One."),
                        commentsHaveNextPage = true,
                        commentsEndCursor = "cursor_after_first_comments",
                    ),
                )
            github.reviewThreadAnswers +=
                reviewCommentPage(
                    hasNextPage = false,
                    endCursor = null,
                    reviewComment("comment_2", rin, "Two."),
                )

            val thread = fetchThreads().single()

            assertEquals(listOf("comment_1", "comment_2"), thread.comments.map { it.id })
            assertTrue("thread_with_many_comments" in github.graphqlRequests.last())
            assertTrue("cursor_after_first_comments" in github.graphqlRequests.last())
        }

    @Test
    fun `Return null when GitHub has no such pull request for the user`() =
        runBlocking<Unit> {
            github.reviewThreadAnswers +=
                """{"data":{"repository":null},"errors":[{"type":"NOT_FOUND","path":["repository"],"message":"Could not resolve to a Repository."}]}"""

            val threads = githubApi.fetchReviewThreads(rinTokens, ChangeListId("acme", "gone", 1))

            assertNull(threads)
        }

    private val github = FakeGitHub()
    private val githubApi = GitHubApi(github.http)
    private val sam = GitHubUser("sam-author", "Sam Ortega", "https://avatars.example/sam.png")
    private val rin = GitHubUser("rin-reviewer", "Rin Reviewer", "https://avatars.example/rin.png")
    private val rinTokens =
        UserTokens(
            userId = 42,
            login = "rin-reviewer",
            accessToken = "ghu_rin",
            accessExpiresAt = 0,
            refreshToken = "ghr_rin",
            refreshExpiresAt = 0,
        )

    private suspend fun fetchThreads() =
        checkNotNull(githubApi.fetchReviewThreads(rinTokens, ChangeListId("acme", "widgets", 7)))
}

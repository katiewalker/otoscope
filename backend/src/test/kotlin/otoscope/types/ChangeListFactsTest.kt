package otoscope.types

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import otoscope.api.model.Activity
import otoscope.api.model.ActivityKind
import otoscope.api.model.ReasonForShowing

class ChangeListFactsTest {
    @Test
    fun `Show "not reviewed yet" and "opened" for a CL the user hasn't reviewed`() {
        val cl = facts(openedAt = hour(1), latestCommitAt = hour(0))

        val s = cl.toSummary()

        assertEquals(ReasonForShowing.NOT_REVIEWED_YET, s.reason)
        assertEquals(Activity(ActivityKind.OPENED, hour(1).toString()), s.lastActivity)
    }

    @Test
    fun `Show "pushed" when the author pushed after opening a CL the user hasn't reviewed`() {
        val cl = facts(openedAt = hour(0), latestCommitAt = hour(5))

        val s = cl.toSummary()

        assertEquals(ReasonForShowing.NOT_REVIEWED_YET, s.reason)
        assertEquals(Activity(ActivityKind.PUSHED, hour(5).toString()), s.lastActivity)
    }

    @Test
    fun `Leave a CL off the list when nothing happened after the user's review`() {
        val cl = facts(openedAt = hour(0), latestCommitAt = hour(0), reviewedAt = hour(2))

        val waiting = cl.isWaitingOnUser()

        assertFalse(waiting)
    }

    @Test
    fun `Bring a CL back for another round when the author pushes after the review`() {
        val cl = facts(openedAt = hour(0), latestCommitAt = hour(3), reviewedAt = hour(2))

        val s = cl.toSummary()

        assertEquals(ReasonForShowing.BACK_FOR_ANOTHER_ROUND, s.reason)
        assertEquals(Activity(ActivityKind.PUSHED, hour(3).toString()), s.lastActivity)
    }

    @Test
    fun `Bring a CL back for another round when the author replies after the review`() {
        val cl =
            facts(
                openedAt = hour(0),
                latestCommitAt = hour(0),
                reviewedAt = hour(2),
                replies = listOf(hour(1), hour(4)),
            )

        val s = cl.toSummary()

        assertEquals(ReasonForShowing.BACK_FOR_ANOTHER_ROUND, s.reason)
        assertEquals(Activity(ActivityKind.REPLIED, hour(4).toString()), s.lastActivity)
    }

    @Test
    fun `Ignore author replies from before the review`() {
        val cl =
            facts(
                openedAt = hour(0),
                latestCommitAt = hour(0),
                reviewedAt = hour(2),
                replies = listOf(hour(1)),
            )

        val waiting = cl.isWaitingOnUser()

        assertFalse(waiting)
    }

    @Test
    fun `Bring a CL back for another round when the author asks for another review without pushing`() {
        val cl =
            facts(
                openedAt = hour(0),
                latestCommitAt = hour(0),
                reviewedAt = hour(2),
                requestedAt = listOf(hour(0), hour(6)),
            )

        val s = cl.toSummary()

        assertEquals(ReasonForShowing.BACK_FOR_ANOTHER_ROUND, s.reason)
        assertEquals(Activity(ActivityKind.REVIEW_REQUESTED, hour(6).toString()), s.lastActivity)
    }

    @Test
    fun `Ignore review requests from before the review`() {
        val cl =
            facts(
                openedAt = hour(0),
                latestCommitAt = hour(0),
                reviewedAt = hour(2),
                requestedAt = listOf(hour(0)),
            )

        val waiting = cl.isWaitingOnUser()

        assertFalse(waiting)
    }

    @Test
    fun `Leave the user's own CLs off the list`() {
        val rinsOwn = facts(userIsAuthor = true, openedAt = hour(0), latestCommitAt = hour(0))

        val waiting = rinsOwn.isWaitingOnUser()

        assertFalse(waiting)
    }

    @Test
    fun `Show "waiting on author" for a CL with nothing new since the user's review`() {
        val cl = facts(openedAt = hour(0), latestCommitAt = hour(0), reviewedAt = hour(2))

        val s = cl.toSummary()

        assertEquals(ReasonForShowing.WAITING_ON_AUTHOR, s.reason)
    }

    private fun hour(n: Int) = Instant.parse("2026-12-01T00:00:00Z").plusSeconds(n * 3600L)

    /**
     * A CL in acme/widgets whose latest commit was pushed at [latestCommitAt]. If [reviewedAt] is
     * set, the user reviewed the latest commit pushed by then.
     */
    private fun facts(
        userIsAuthor: Boolean = false,
        openedAt: Instant,
        latestCommitAt: Instant,
        reviewedAt: Instant? = null,
        requestedAt: List<Instant> = emptyList(),
        replies: List<Instant> = emptyList(),
    ) =
        ChangeListFacts(
            about =
                ChangeListFacts.About(
                    id = ChangeListId("acme", "widgets", 1),
                    title = "Add a gear",
                    author =
                        GitHubUser(
                            login = "sam-author",
                            name = null,
                            avatarUrl = "https://example.com/a.png",
                        ),
                    openedAt = openedAt,
                    additions = 10,
                    deletions = 2,
                    changedFiles = 3,
                ),
            userIsAuthor = userIsAuthor,
            lastReview =
                reviewedAt?.let {
                    ChangeListFacts.Review(
                        it,
                        if (latestCommitAt <= it) "latest-commit" else "earlier-commit",
                    )
                },
            latestCommit = ChangeListFacts.CommitPoint("latest-commit", latestCommitAt),
            reviewRequests =
                ChangeListFacts.ReviewRequests(
                    pending = requestedAt.isNotEmpty(),
                    madeAt = requestedAt,
                ),
            authorRepliesAt = replies,
        )
}

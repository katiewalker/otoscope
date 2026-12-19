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
        val changeList = facts(openedAt = hour(1), latestCommitAt = hour(0))

        val summary = changeList.toSummary()

        assertEquals(ReasonForShowing.NOT_REVIEWED_YET, summary.reason)
        assertEquals(Activity(ActivityKind.OPENED, hour(1).toString()), summary.lastActivity)
    }

    @Test
    fun `Show "pushed" when the author pushed after opening a CL the user hasn't reviewed`() {
        val changeList = facts(openedAt = hour(0), latestCommitAt = hour(5))

        val summary = changeList.toSummary()

        assertEquals(ReasonForShowing.NOT_REVIEWED_YET, summary.reason)
        assertEquals(Activity(ActivityKind.PUSHED, hour(5).toString()), summary.lastActivity)
    }

    @Test
    fun `Leave a CL off the list when nothing happened after the user's review`() {
        val changeList = facts(openedAt = hour(0), latestCommitAt = hour(0), reviewedAt = hour(2))

        val waiting = changeList.isWaitingOnUser()

        assertFalse(waiting)
    }

    @Test
    fun `Leave a CL off the list when the author only pushes after the review`() {
        val changeList = facts(openedAt = hour(0), latestCommitAt = hour(3), reviewedAt = hour(2))

        val waiting = changeList.isWaitingOnUser()

        assertFalse(waiting)
    }

    @Test
    fun `Bring a CL back for another round when the author comments after the review`() {
        val changeList =
            facts(
                openedAt = hour(0),
                latestCommitAt = hour(0),
                reviewedAt = hour(2),
                authorCommentedAt = hour(4),
            )

        val summary = changeList.toSummary()

        assertEquals(ReasonForShowing.BACK_FOR_ANOTHER_ROUND, summary.reason)
        assertEquals(Activity(ActivityKind.REPLIED, hour(4).toString()), summary.lastActivity)
    }

    @Test
    fun `Ignore author comments from before the review`() {
        val changeList =
            facts(
                openedAt = hour(0),
                latestCommitAt = hour(0),
                reviewedAt = hour(2),
                authorCommentedAt = hour(1),
            )

        val waiting = changeList.isWaitingOnUser()

        assertFalse(waiting)
    }

    @Test
    fun `Bring a CL back for another round when the author asks for another review`() {
        val changeList =
            facts(
                openedAt = hour(0),
                latestCommitAt = hour(0),
                reviewedAt = hour(2),
                reviewRequested = true,
                updatedAt = hour(6),
            )

        val summary = changeList.toSummary()

        assertEquals(ReasonForShowing.BACK_FOR_ANOTHER_ROUND, summary.reason)
        assertEquals(
            Activity(ActivityKind.REVIEW_REQUESTED, hour(6).toString()),
            summary.lastActivity,
        )
    }

    @Test
    fun `Leave the user's own CLs off the list`() {
        val rinsOwn = facts(userIsAuthor = true, openedAt = hour(0), latestCommitAt = hour(0))

        val waiting = rinsOwn.isWaitingOnUser()

        assertFalse(waiting)
    }

    @Test
    fun `Show "waiting on author" for a CL with nothing new since the user's review`() {
        val changeList = facts(openedAt = hour(0), latestCommitAt = hour(0), reviewedAt = hour(2))

        val summary = changeList.toSummary()

        assertEquals(ReasonForShowing.WAITING_ON_AUTHOR, summary.reason)
    }

    private fun hour(n: Int) = Instant.parse("2026-12-01T00:00:00Z").plusSeconds(n * 3600L)

    /** A CL in acme/widgets whose latest commit was made at [latestCommitAt]. */
    private fun facts(
        userIsAuthor: Boolean = false,
        openedAt: Instant,
        latestCommitAt: Instant,
        reviewedAt: Instant? = null,
        reviewRequested: Boolean = false,
        updatedAt: Instant = latestCommitAt,
        authorCommentedAt: Instant? = null,
    ) =
        ChangeListFacts(
            id = ChangeListId("acme", "widgets", 1),
            title = "Add a gear",
            author =
                GitHubUser(
                    login = "sam-author",
                    name = null,
                    avatarUrl = "https://example.com/a.png",
                ),
            openedAt = openedAt,
            updatedAt = updatedAt,
            additions = 10,
            deletions = 2,
            changedFiles = 3,
            userIsAuthor = userIsAuthor,
            lastReviewedAt = reviewedAt,
            latestCommitAt = latestCommitAt,
            reviewRequested = reviewRequested,
            authorCommentedAt = authorCommentedAt,
        )
}

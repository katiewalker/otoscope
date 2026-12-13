package otoscope

import otoscope.api.model.Activity
import otoscope.api.model.ActivityKind
import otoscope.api.model.ChangeListRef
import otoscope.api.model.Person
import otoscope.api.model.ReasonForShowing
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
class SummarizeTest {
    @Test fun `Show "not reviewed yet" and "opened" for a CL the user hasn't reviewed`() {
        val cl = facts(openedAt = hour(1), latestCommitAt = hour(0))

        val s = summarize(cl)

        assertEquals(ReasonForShowing.NOT_REVIEWED_YET, s.reason)
        assertEquals(Activity(ActivityKind.OPENED, hour(1).toString()), s.lastActivity)
    }

    @Test fun `Show "pushed" when the author pushed after opening a CL the user hasn't reviewed`() {
        val cl = facts(openedAt = hour(0), latestCommitAt = hour(5))

        val s = summarize(cl)

        assertEquals(ReasonForShowing.NOT_REVIEWED_YET, s.reason)
        assertEquals(Activity(ActivityKind.PUSHED, hour(5).toString()), s.lastActivity)
    }

    @Test fun `Show "waiting on author" when nothing happened after the user's review`() {
        val cl = facts(openedAt = hour(0), latestCommitAt = hour(0), reviewedAt = hour(2))

        val s = summarize(cl)

        assertEquals(ReasonForShowing.WAITING_ON_AUTHOR, s.reason)
    }

    @Test fun `Bring a CL back for another round when the author pushes after the review`() {
        val cl = facts(openedAt = hour(0), latestCommitAt = hour(3), reviewedAt = hour(2))

        val s = summarize(cl)

        assertEquals(ReasonForShowing.BACK_FOR_ANOTHER_ROUND, s.reason)
        assertEquals(Activity(ActivityKind.PUSHED, hour(3).toString()), s.lastActivity)
    }

    @Test fun `Bring a CL back for another round when the author replies after the review`() {
        val cl = facts(openedAt = hour(0), latestCommitAt = hour(0), reviewedAt = hour(2), replies = listOf(hour(1), hour(4)))

        val s = summarize(cl)

        assertEquals(ReasonForShowing.BACK_FOR_ANOTHER_ROUND, s.reason)
        assertEquals(Activity(ActivityKind.REPLIED, hour(4).toString()), s.lastActivity)
    }

    @Test fun `Ignore author replies from before the review`() {
        val cl = facts(openedAt = hour(0), latestCommitAt = hour(0), reviewedAt = hour(2), replies = listOf(hour(1)))

        val s = summarize(cl)

        assertEquals(ReasonForShowing.WAITING_ON_AUTHOR, s.reason)
    }

    @Test fun `Bring a CL back for another round when the author asks for another review without pushing`() {
        val cl = facts(openedAt = hour(0), latestCommitAt = hour(0), reviewedAt = hour(2), requestedAt = listOf(hour(0), hour(6)))

        val s = summarize(cl)

        assertEquals(ReasonForShowing.BACK_FOR_ANOTHER_ROUND, s.reason)
        assertEquals(Activity(ActivityKind.REVIEW_REQUESTED, hour(6).toString()), s.lastActivity)
    }

    @Test fun `Ignore review requests from before the review`() {
        val cl = facts(openedAt = hour(0), latestCommitAt = hour(0), reviewedAt = hour(2), requestedAt = listOf(hour(0)))

        val s = summarize(cl)

        assertEquals(ReasonForShowing.WAITING_ON_AUTHOR, s.reason)
    }

    @Test fun `Leave the user's own CLs and CLs waiting on the author off the list, and sort the rest by latest activity`() {
        val openedAt1 = facts(number = 1, openedAt = hour(1), latestCommitAt = hour(0))
        val pushedAt9 = facts(number = 2, openedAt = hour(0), latestCommitAt = hour(9))
        val waitingOnAuthor = facts(number = 3, openedAt = hour(0), latestCommitAt = hour(0), reviewedAt = hour(2))
        val rinsOwn = facts(number = 4, author = "Rin-Reviewer", openedAt = hour(0), latestCommitAt = hour(0))
        val repliedAt5 = facts(number = 5, openedAt = hour(0), latestCommitAt = hour(0), reviewedAt = hour(2), replies = listOf(hour(5)))

        val list = waitingOnUser(listOf(openedAt1, pushedAt9, waitingOnAuthor, rinsOwn, repliedAt5), login = "rin-reviewer")

        assertEquals(listOf(2, 5, 1), list.map { it.changeList.changeListNumber })
    }

    private fun hour(n: Int) = Instant.parse("2026-12-01T00:00:00Z").plusSeconds(n * 3600L)

    /**
     * A CL in acme/widgets whose latest commit was pushed at [latestCommitAt]. If [reviewedAt] is set,
     * the user reviewed the latest commit pushed by then.
     */
    private fun facts(
        number: Int = 1,
        author: String = "sam-author",
        openedAt: Instant,
        latestCommitAt: Instant,
        reviewedAt: Instant? = null,
        requestedAt: List<Instant> = emptyList(),
        replies: List<Instant> = emptyList(),
    ) = ChangeListFacts(
        ref = ChangeListRef("acme", "widgets", number),
        title = "CL $number",
        author = Person(username = author, avatarUrl = "https://example.com/a.png"),
        openedAt = openedAt,
        additions = 10, deletions = 2, changedFiles = 3,
        lastReview = reviewedAt?.let { ChangeListFacts.Review(it, if (latestCommitAt <= it) "latest-commit" else "earlier-commit") },
        latestCommit = ChangeListFacts.CommitPoint("latest-commit", latestCommitAt),
        reviewRequested = requestedAt.isNotEmpty(),
        reviewRequestedAt = requestedAt,
        authorRepliesAt = replies,
    )
}

package otoscope

import otoscope.api.model.ActivityKind
import otoscope.api.model.ChangeListRef
import otoscope.api.model.Person
import otoscope.api.model.Reason
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
class SummarizeTest {
    @Test fun `Show "not reviewed yet" and "opened" for a CL the user hasn't reviewed`() {
        val s = summary(facts(requested = true, requestedAt = listOf(hour(0))))
        assertEquals(Reason.NOT_REVIEWED_YET, s.reason)
        assertEquals(ActivityKind.OPENED, s.lastActivity.kind)
        assertEquals(hour(0).toString(), s.lastActivity.at)
    }

    @Test fun `Show "pushed" when the author pushed after opening a CL the user hasn't reviewed`() {
        val s = summary(facts(latestCommit = pushed(atHour = 5)))
        assertEquals(ActivityKind.PUSHED, s.lastActivity.kind)
    }

    @Test fun `Leave a CL off the list when nothing happened after the user's review`() {
        assertNull(summarize(facts(lastReview = reviewed(atHour = 2))))
    }

    @Test fun `Bring a CL back for another round when the author pushes after the review`() {
        val s = summary(facts(lastReview = reviewed(atHour = 2), latestCommit = pushed(atHour = 3)))
        assertEquals(Reason.BACK_FOR_ANOTHER_ROUND, s.reason)
        assertEquals(ActivityKind.PUSHED, s.lastActivity.kind)
        assertEquals(hour(3).toString(), s.lastActivity.at)
    }

    @Test fun `Bring a CL back for another round when the author replies after the review`() {
        val s = summary(facts(lastReview = reviewed(atHour = 2), replies = listOf(hour(1), hour(4))))
        assertEquals(Reason.BACK_FOR_ANOTHER_ROUND, s.reason)
        assertEquals(ActivityKind.REPLIED, s.lastActivity.kind)
        assertEquals(hour(4).toString(), s.lastActivity.at)
    }

    @Test fun `Ignore author replies from before the review`() {
        assertNull(summarize(facts(lastReview = reviewed(atHour = 2), replies = listOf(hour(1)))))
    }

    @Test fun `Bring a CL back for another round when the author asks for another review without pushing`() {
        val s = summary(facts(lastReview = reviewed(atHour = 2), requested = true, requestedAt = listOf(hour(0), hour(6))))
        assertEquals(Reason.BACK_FOR_ANOTHER_ROUND, s.reason)
        assertEquals(ActivityKind.REVIEW_REQUESTED, s.lastActivity.kind)
        assertEquals(hour(6).toString(), s.lastActivity.at)
    }

    @Test fun `Ignore review requests from before the review`() {
        assertNull(summarize(facts(lastReview = reviewed(atHour = 2), requested = true, requestedAt = listOf(hour(0)))))
    }

    @Test fun `Leave the user's own CLs and CLs waiting on the author off the list, and sort the rest by latest activity`() {
        val list = waitingOnUser(listOf(
            facts(number = 1),                                                        // opened at hour 0
            facts(number = 2, latestCommit = pushed(atHour = 9)),                     // pushed at hour 9
            facts(number = 3, lastReview = reviewed(atHour = 2)),                     // waiting on the author
            facts(number = 4, author = "Rin-Reviewer"),                               // the user's own CL
            facts(number = 5, lastReview = reviewed(atHour = 2), replies = listOf(hour(5))), // replied at hour 5
        ), login = "rin-reviewer")
        assertEquals(listOf(2, 5, 1), list.map { it.changeList.changeListNumber })
    }

    // Each CL is opened at hour 0, with one commit pushed just before.

    private fun hour(n: Int) = Instant.parse("2026-12-01T00:00:00Z").plusSeconds(n * 3600L)

    private fun reviewed(atHour: Int) = ChangeListFacts.Review(hour(atHour), FIRST_COMMIT)

    private fun pushed(atHour: Int) = ChangeListFacts.CommitPoint("second-commit", hour(atHour))

    private fun facts(
        number: Int = 1,
        author: String = "sam-author",
        lastReview: ChangeListFacts.Review? = null,
        latestCommit: ChangeListFacts.CommitPoint? = ChangeListFacts.CommitPoint(FIRST_COMMIT, hour(-1)),
        requested: Boolean = false,
        requestedAt: List<Instant> = emptyList(),
        replies: List<Instant> = emptyList(),
    ) = ChangeListFacts(
        ref = ChangeListRef("acme", "widgets", number),
        title = "CL $number",
        author = Person(username = author, avatarUrl = "https://example.com/a.png"),
        openedAt = hour(0),
        additions = 10, deletions = 2, changedFiles = 3,
        lastReview = lastReview,
        latestCommit = latestCommit,
        reviewRequested = requested,
        reviewRequestedAt = requestedAt,
        authorRepliesAt = replies,
    )

    /** A CL that's on the list (not waiting on the author). */
    private fun summary(f: ChangeListFacts) = assertNotNull(summarize(f))

    private companion object {
        const val FIRST_COMMIT = "first-commit"
    }
}

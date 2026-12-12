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
    private fun t(h: Int) = Instant.parse("2026-12-01T00:00:00Z").plusSeconds(h * 3600L)

    private fun facts(
        number: Int = 1,
        author: String = "katiewalker-agent",
        lastReview: ChangeListFacts.Review? = null,
        latestCommit: ChangeListFacts.CommitPoint? = ChangeListFacts.CommitPoint("c1", t(-1)),
        requested: Boolean = false,
        requestedAt: List<Instant> = emptyList(),
        replies: List<Instant> = emptyList(),
    ) = ChangeListFacts(
        ref = ChangeListRef("katiewalker", "otoscope", number),
        title = "CL $number",
        author = Person(username = author, avatarUrl = "https://example.com/a.png"),
        openedAt = t(0),
        additions = 10, deletions = 2, changedFiles = 3,
        lastReview = lastReview,
        latestCommit = latestCommit,
        reviewRequested = requested,
        reviewRequestedAt = requestedAt,
        authorRepliesAt = replies,
    )

    /** A CL that's on the list (not waiting on the author). */
    private fun summary(f: ChangeListFacts) = assertNotNull(summarize(f))

    @Test fun `no review is not reviewed yet, opened`() {
        val s = summary(facts(requested = true, requestedAt = listOf(t(0))))
        assertEquals(Reason.NOT_REVIEWED_YET, s.reason)
        assertEquals(ActivityKind.OPENED, s.lastActivity.kind)
        assertEquals(t(0).toString(), s.lastActivity.at)
    }

    @Test fun `no review with a later push shows pushed`() {
        val s = summary(facts(latestCommit = ChangeListFacts.CommitPoint("c2", t(5))))
        assertEquals(ActivityKind.PUSHED, s.lastActivity.kind)
    }

    @Test fun `reviewed with nothing new is waiting on author, so off the list`() {
        assertNull(summarize(facts(lastReview = ChangeListFacts.Review(t(2), "c1"))))
    }

    @Test fun `push after review is back for another round`() {
        val s = summary(facts(
            lastReview = ChangeListFacts.Review(t(2), "c1"),
            latestCommit = ChangeListFacts.CommitPoint("c2", t(3)),
        ))
        assertEquals(Reason.BACK_FOR_ANOTHER_ROUND, s.reason)
        assertEquals(ActivityKind.PUSHED, s.lastActivity.kind)
        assertEquals(t(3).toString(), s.lastActivity.at)
    }

    @Test fun `author reply after review is back, older reply is not`() {
        val back = summary(facts(lastReview = ChangeListFacts.Review(t(2), "c1"), replies = listOf(t(1), t(4))))
        assertEquals(Reason.BACK_FOR_ANOTHER_ROUND, back.reason)
        assertEquals(ActivityKind.REPLIED, back.lastActivity.kind)
        assertEquals(t(4).toString(), back.lastActivity.at)
        assertNull(summarize(facts(lastReview = ChangeListFacts.Review(t(2), "c1"), replies = listOf(t(1)))))
    }

    @Test fun `re-request without new commits is back, review requested`() {
        val s = summary(facts(
            lastReview = ChangeListFacts.Review(t(2), "c1"),
            requested = true, requestedAt = listOf(t(0), t(6)),
        ))
        assertEquals(Reason.BACK_FOR_ANOTHER_ROUND, s.reason)
        assertEquals(ActivityKind.REVIEW_REQUESTED, s.lastActivity.kind)
        assertEquals(t(6).toString(), s.lastActivity.at)
    }

    @Test fun `request from before the review doesn't count`() {
        assertNull(summarize(facts(lastReview = ChangeListFacts.Review(t(2), "c1"), requested = true, requestedAt = listOf(t(0)))))
    }

    @Test fun `list drops waiting and own CLs and sorts by activity`() {
        val list = waitingOnUser(listOf(
            facts(number = 1),                                                                       // opened t0
            facts(number = 2, latestCommit = ChangeListFacts.CommitPoint("c2", t(9))),               // pushed t9
            facts(number = 3, lastReview = ChangeListFacts.Review(t(2), "c1")),                      // waiting
            facts(number = 4, author = "KatieWalker"),                                               // own CL
            facts(number = 5, lastReview = ChangeListFacts.Review(t(2), "c1"), replies = listOf(t(5))), // replied t5
        ), login = "katiewalker")
        assertEquals(listOf(2, 5, 1), list.map { it.changeList.changeListNumber })
    }
}

package otoscope.webhooks

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import otoscope.types.ChangeListId

class ChangeListChangeTest {
    @Test
    fun `Read the change each followed event and action reports, and the CL it's about`() {
        val followed =
            listOf(
                Triple("pull_request", pullRequestEvent("opened"), ChangeKind.OPENED),
                Triple("pull_request", pullRequestEvent("synchronize"), ChangeKind.PUSHED),
                Triple(
                    "pull_request",
                    pullRequestEvent("review_requested"),
                    ChangeKind.REVIEW_REQUESTED,
                ),
                Triple(
                    "pull_request",
                    pullRequestEvent("closed", merged = false),
                    ChangeKind.CLOSED,
                ),
                Triple(
                    "pull_request",
                    pullRequestEvent("closed", merged = true),
                    ChangeKind.MERGED,
                ),
                Triple(
                    "pull_request_review",
                    pullRequestEvent("submitted"),
                    ChangeKind.REVIEW_SUBMITTED,
                ),
                Triple(
                    "pull_request_review_comment",
                    pullRequestEvent("created"),
                    ChangeKind.REVIEW_COMMENT_CREATED,
                ),
                Triple(
                    "pull_request_review_comment",
                    pullRequestEvent("edited"),
                    ChangeKind.REVIEW_COMMENT_EDITED,
                ),
                Triple(
                    "pull_request_review_thread",
                    pullRequestEvent("resolved"),
                    ChangeKind.THREAD_RESOLVED,
                ),
                Triple(
                    "pull_request_review_thread",
                    pullRequestEvent("unresolved"),
                    ChangeKind.THREAD_REOPENED,
                ),
            )

        val changes = followed.map { (event, payload, _) ->
            ChangeListChange.fromWebhook(event, payload)
        }

        assertEquals(
            followed.map { (_, _, kind) ->
                ChangeListChange(ChangeListId("acme", "widgets", 7), kind)
            },
            changes,
        )
    }

    @Test
    fun `Ignore events and actions otoscope doesn't follow`() {
        val ignored =
            listOf(
                "pull_request" to pullRequestEvent("labeled"),
                "pull_request_review" to pullRequestEvent("dismissed"),
                "pull_request_review_comment" to pullRequestEvent("deleted"),
                "push" to pullRequestEvent("created"),
                "ping" to
                    Json.parseToJsonElement("""{"zen":"Keep it logically awesome."}""").jsonObject,
            )

        val changes = ignored.map { (event, payload) ->
            ChangeListChange.fromWebhook(event, payload)
        }

        assertEquals(List(ignored.size) { null }, changes)
    }

    @Test
    fun `Ignore an event that doesn't say which CL it's about`() {
        val payload =
            Json.parseToJsonElement(
                    """{"action":"opened","repository":{"name":"widgets","owner":{"login":"acme"}}}""",
                )
                .jsonObject

        val change = ChangeListChange.fromWebhook("pull_request", payload)

        assertNull(change)
    }

    private fun pullRequestEvent(action: String, merged: Boolean = false) =
        Json.parseToJsonElement(
                """{"action":"$action","number":7,"pull_request":{"number":7,"merged":$merged},""" +
                    """"repository":{"name":"widgets","owner":{"login":"acme"}}}""",
            )
            .jsonObject
}

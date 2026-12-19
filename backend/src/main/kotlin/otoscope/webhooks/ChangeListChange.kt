package otoscope.webhooks

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import otoscope.types.ChangeListId

/**
 * One thing that happened to a CL, as told by a GitHub webhook
 * (https://docs.github.com/en/webhooks/webhook-events-and-payloads).
 *
 * ```
 * ChangeListChange.fromWebhook(event = "pull_request", payload)?.let { bus.publish(it) }
 * ```
 */
data class ChangeListChange(val id: ChangeListId, val kind: ChangeKind) {
    companion object {
        // A push to a CL's branch reaches GitHub as a "synchronize"; the push event itself doesn't
        // say which CLs it belongs to.
        private val KINDS =
            mapOf(
                ("pull_request" to "opened") to ChangeKind.OPENED,
                ("pull_request" to "synchronize") to ChangeKind.PUSHED,
                ("pull_request" to "review_requested") to ChangeKind.REVIEW_REQUESTED,
                ("pull_request" to "closed") to ChangeKind.CLOSED,
                ("pull_request_review" to "submitted") to ChangeKind.REVIEW_SUBMITTED,
                ("pull_request_review_comment" to "created") to ChangeKind.REVIEW_COMMENT_CREATED,
                ("pull_request_review_comment" to "edited") to ChangeKind.REVIEW_COMMENT_EDITED,
                ("pull_request_review_thread" to "resolved") to ChangeKind.THREAD_RESOLVED,
                ("pull_request_review_thread" to "unresolved") to ChangeKind.THREAD_REOPENED,
            )

        /**
         * The change that [event] with [payload] reports, or null if otoscope doesn't follow it.
         */
        fun fromWebhook(event: String?, payload: JsonObject): ChangeListChange? {
            val action = payload["action"]?.jsonPrimitive?.content
            val pullRequest = payload["pull_request"]?.jsonObject
            val repository = payload["repository"]?.jsonObject
            val kind = KINDS[event to action] ?: return null
            val owner = repository?.get("owner")?.jsonObject?.get("login")?.jsonPrimitive?.content
            val repo = repository?.get("name")?.jsonPrimitive?.content
            val number = pullRequest?.get("number")?.jsonPrimitive?.int
            if (owner == null || repo == null || number == null) return null
            val merged = pullRequest["merged"]?.jsonPrimitive?.boolean == true
            return ChangeListChange(
                ChangeListId(owner, repo, number),
                if (kind == ChangeKind.CLOSED && merged) ChangeKind.MERGED else kind,
            )
        }
    }
}

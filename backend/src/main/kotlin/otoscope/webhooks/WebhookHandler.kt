package otoscope.webhooks

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.slf4j.LoggerFactory
import otoscope.GitHubApi
import otoscope.GitHubAuth
import otoscope.NotSignedIn
import otoscope.types.ChangeListId

/**
 * Receives GitHub App webhooks. It acts on github_app_authorization (the user revoked otoscope),
 * and publishes changes to CLs that a signed-in user reviews on [bus].
 */
class WebhookHandler(
    private val verifier: WebhookVerifier,
    private val auth: GitHubAuth,
    private val github: GitHubApi,
    private val bus: ChangeBus,
) {
    private val log = LoggerFactory.getLogger(WebhookHandler::class.java)
    private val deliveries = DeliveryIds()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun handle(
        event: String?,
        delivery: String?,
        signature: String?,
        body: ByteArray,
    ): WebhookResult {
        if (!verifier.isValid(body, signature)) {
            log.warn("Dropped webhook {} ({}): bad signature", delivery, event)
            return WebhookResult.BAD_SIGNATURE
        }
        if (delivery == null || !deliveries.firstTime(delivery)) {
            log.info("Ignored repeated webhook {} ({})", delivery, event)
            return WebhookResult.DUPLICATE
        }
        val parsed = runCatching { json.parseToJsonElement(body.decodeToString()).jsonObject }
        val payload = parsed.getOrNull()
        val action = payload?.get("action")?.jsonPrimitive?.content
        log.info(
            "Webhook {} event={} action={} {}",
            delivery,
            event,
            action,
            payload?.describe().orEmpty(),
        )
        if (payload == null) return WebhookResult.ACCEPTED
        if (event == "github_app_authorization" && action == "revoked") {
            payload["sender"]?.jsonObject?.get("id")?.jsonPrimitive?.long?.let {
                auth.forget(it)
            }
        }
        ChangeListChange.fromWebhook(event, payload)?.let { change ->
            if (isReviewedBySignedInUser(change.id)) {
                bus.publish(change)
            } else {
                log.info("Dropped {} on {}: no signed-in user reviews it", change.kind, change.id)
            }
        }
        return WebhookResult.ACCEPTED
    }

    private suspend fun isReviewedBySignedInUser(id: ChangeListId): Boolean {
        for (signIn in auth.signedInUsers()) {
            val isReviewer =
                try {
                    auth.asUser(signIn) { github.fetchChangeList(it, id)?.facts?.userIsReviewer() }
                } catch (exception: NotSignedIn) {
                    log.info("Skipped user {}: {}", signIn.userId, exception.message)
                    null
                }
            if (isReviewer == true) return true
        }
        return false
    }

    private fun JsonObject.describe(): String {
        val repo = get("repository")?.jsonObject?.get("full_name")?.jsonPrimitive?.content
        val pr =
            (get("pull_request") ?: get("issue"))?.jsonObject?.get("number")?.jsonPrimitive?.content
        return listOfNotNull(repo, pr?.let { "#$it" }).joinToString("")
    }
}

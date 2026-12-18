package otoscope.webhooks

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.slf4j.LoggerFactory
import otoscope.GitHubAuth

/**
 * Receives GitHub App webhooks. In M1 it verifies and logs them, and acts on
 * github_app_authorization (the user revoked otoscope). Live updates come in M8.
 */
class WebhookHandler(private val verifier: WebhookVerifier, private val auth: GitHubAuth) {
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
        if (payload != null && event == "github_app_authorization" && action == "revoked") {
            payload["sender"]?.jsonObject?.get("id")?.jsonPrimitive?.long?.let {
                auth.forget(it)
            }
        }
        return WebhookResult.ACCEPTED
    }

    private fun JsonObject.describe(): String {
        val repo = get("repository")?.jsonObject?.get("full_name")?.jsonPrimitive?.content
        val pr =
            (get("pull_request") ?: get("issue"))?.jsonObject?.get("number")?.jsonPrimitive?.content
        return listOfNotNull(repo, pr?.let { "#$it" }).joinToString("")
    }
}

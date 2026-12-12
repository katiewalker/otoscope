package otoscope

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.slf4j.LoggerFactory
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Checks GitHub's webhook signature header, comparing in constant time
 * (https://docs.github.com/en/webhooks/using-webhooks/validating-webhook-deliveries).
 *
 * ```
 * WebhookVerifier(secret).isValid(body, request.header("X-Hub-Signature-256"))
 * ```
 */
class WebhookVerifier(secret: String) {
    private val key = SecretKeySpec(secret.encodeToByteArray(), "HmacSHA256")

    fun isValid(body: ByteArray, signatureHeader: String?): Boolean {
        if (signatureHeader == null || !signatureHeader.startsWith("sha256=")) return false
        val mac = Mac.getInstance("HmacSHA256").apply { init(key) }
        val expected = "sha256=" + mac.doFinal(body).toHex()
        return MessageDigest.isEqual(expected.encodeToByteArray(), signatureHeader.encodeToByteArray())
    }
}

/** Remembers recent delivery IDs so a replayed webhook is ignored. */
class DeliveryIds {
    // The oldest IDs drop off once this many are held; GitHub redelivers within minutes, not days.
    private val seen = object : LinkedHashMap<String, Unit>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?) = size > 10_000
    }

    /** True the first time an ID is seen. */
    @Synchronized
    fun firstTime(id: String): Boolean = seen.put(id, Unit) == null
}

enum class WebhookResult { ACCEPTED, BAD_SIGNATURE, DUPLICATE }

/**
 * Receives GitHub App webhooks. In M1 it verifies and logs them, and acts on
 * github_app_authorization (the user revoked otoscope). Live updates come in M8.
 */
class WebhookHandler(private val verifier: WebhookVerifier, private val auth: GitHubAuth) {
    private val log = LoggerFactory.getLogger(WebhookHandler::class.java)
    private val deliveries = DeliveryIds()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun handle(event: String?, delivery: String?, signature: String?, body: ByteArray): WebhookResult {
        if (!verifier.isValid(body, signature)) {
            log.warn("Dropped webhook {} ({}): bad signature", delivery, event)
            return WebhookResult.BAD_SIGNATURE
        }
        if (delivery == null || !deliveries.firstTime(delivery)) {
            log.info("Ignored repeated webhook {} ({})", delivery, event)
            return WebhookResult.DUPLICATE
        }
        val payload = runCatching { json.parseToJsonElement(body.decodeToString()).jsonObject }.getOrNull()
        val action = payload?.get("action")?.jsonPrimitive?.content
        log.info("Webhook {} event={} action={} {}", delivery, event, action, payload?.describe() ?: "")
        if (event == "github_app_authorization" && action == "revoked") {
            payload?.get("sender")?.jsonObject?.get("id")?.jsonPrimitive?.long?.let { auth.forget(it) }
        }
        return WebhookResult.ACCEPTED
    }

    private fun JsonObject.describe(): String {
        val repo = get("repository")?.jsonObject?.get("full_name")?.jsonPrimitive?.content
        val pr = (get("pull_request") ?: get("issue"))?.jsonObject?.get("number")?.jsonPrimitive?.content
        return listOfNotNull(repo, pr?.let { "#$it" }).joinToString("")
    }
}

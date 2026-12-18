package otoscope.webhooks

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import otoscope.toHex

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
        return MessageDigest.isEqual(
            expected.encodeToByteArray(),
            signatureHeader.encodeToByteArray(),
        )
    }
}

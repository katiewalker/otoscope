package otoscope.webhooks

import kotlin.test.Test
import kotlin.test.assertEquals

class WebhookVerifierTest {
    @Test
    fun `Accept GitHub's example signature`() {
        // The example from
        // https://docs.github.com/en/webhooks/using-webhooks/validating-webhook-deliveries#testing-the-webhook-payload-validation
        val verifier = WebhookVerifier("It's a Secret to Everybody")
        val body = "Hello, World!".encodeToByteArray()
        val githubsSignature =
            "sha256=757107ea0eb2509fc211221cce984b8a37570b6d7586c22c46f4379c8b043e17"

        val valid = verifier.isValid(body, githubsSignature)

        assertEquals(true, valid)
    }

    @Test
    fun `Refuse a signature made with another secret, or a missing or malformed one`() {
        val verifier = WebhookVerifier("It's a Secret to Everybody")
        val body = "Hello, World!".encodeToByteArray()
        val signedWithAnotherSecret =
            "sha256=0000000000000000000000000000000000000000000000000000000000000000"
        val sha1Style = "sha1=757107ea0eb2509fc211221cce984b8a37570b6d"

        val results =
            listOf(signedWithAnotherSecret, sha1Style, null).map { verifier.isValid(body, it) }

        assertEquals(listOf(false, false, false), results)
    }
}

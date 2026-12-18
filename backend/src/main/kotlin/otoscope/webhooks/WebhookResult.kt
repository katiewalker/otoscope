package otoscope.webhooks

/** What WebhookHandler did with a delivery. */
enum class WebhookResult {
    ACCEPTED,
    BAD_SIGNATURE,
    DUPLICATE,
}

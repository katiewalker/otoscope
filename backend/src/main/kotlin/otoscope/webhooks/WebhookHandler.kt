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
import otoscope.SignIn
import otoscope.repos.RepoCopies
import otoscope.types.ChangeListId

/**
 * Receives GitHub App webhooks. It acts on github_app_authorization (the user revoked otoscope),
 * and publishes changes to CLs that a signed-in user reviews on [bus]. When someone pushes to such
 * a CL, it first downloads the new commits into the repo copy, reading as that user.
 */
class WebhookHandler(
    private val verifier: WebhookVerifier,
    private val auth: GitHubAuth,
    private val github: GitHubApi,
    private val bus: ChangeBus,
    private val copies: RepoCopies,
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
            val reviewer = findSignedInReviewer(change.id)
            if (reviewer == null) {
                log.info("Dropped {} on {}: no signed-in user reviews it", change.kind, change.id)
            } else {
                if (change.kind == ChangeKind.PUSHED) {
                    fetchPush(reviewer, change.id, payload)
                }
                bus.publish(change)
            }
        }
        return WebhookResult.ACCEPTED
    }

    private suspend fun findSignedInReviewer(id: ChangeListId): SignIn? =
        auth.signedInUsers().firstOrNull { signIn ->
            try {
                auth.asUser(signIn) { github.fetchChangeList(it, id)?.facts?.userIsReviewer() } ==
                    true
            } catch (exception: NotSignedIn) {
                log.info("Skipped user {}: {}", signIn.userId, exception.message)
                false
            }
        }

    /** Downloads the pushed commits, reading as [reader]. A failure is logged, not thrown. */
    private suspend fun fetchPush(reader: SignIn, id: ChangeListId, payload: JsonObject) {
        val baseBranch =
            payload["pull_request"]
                ?.jsonObject
                ?.get("base")
                ?.jsonObject
                ?.get("ref")
                ?.jsonPrimitive
                ?.content
        if (baseBranch == null) {
            log.warn("Did not fetch the push to {}: the webhook has no base branch", id)
            return
        }
        try {
            val copy = auth.asUser(reader) { copies.fetchCopy(it.accessToken, id.owner, id.repo) }
            if (copy == null) {
                log.warn(
                    "Did not fetch the push to {}: user {} can't see the repo",
                    id,
                    reader.userId,
                )
            } else {
                copy.fetchPullRequest(id.number, baseBranch)
                log.info("Fetched the push to {}", id)
            }
        } catch (exception: NotSignedIn) {
            log.info("Did not fetch the push to {}: {}", id, exception.message)
        } catch (exception: IllegalStateException) {
            // git exited with an error, e.g. the app lacks the Contents permission.
            log.error("Could not fetch the push to {}", id, exception)
        }
    }

    private fun JsonObject.describe(): String {
        val repo = get("repository")?.jsonObject?.get("full_name")?.jsonPrimitive?.content
        val pr =
            (get("pull_request") ?: get("issue"))?.jsonObject?.get("number")?.jsonPrimitive?.content
        return listOfNotNull(repo, pr?.let { "#$it" }).joinToString("")
    }
}

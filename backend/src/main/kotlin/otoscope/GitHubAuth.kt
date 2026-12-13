package otoscope

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.basicAuth
import io.ktor.client.request.delete
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.header
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.URLBuilder
import io.ktor.http.contentType
import io.ktor.http.parameters
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * Signs users in to the GitHub App, keeps their tokens fresh and runs work as them.
 * Access tokens last 8 hours and refresh tokens 6 months
 * (https://docs.github.com/en/apps/creating-github-apps/authenticating-with-a-github-app/refreshing-user-access-tokens).
 *
 * ```
 * redirect(auth.authorizeUrl(state))               // send the browser to GitHub
 * val signIn = auth.completeSignIn(code)           // on the callback; goes in the cookie
 * val me = auth.asUser(signIn) { github.viewer(it.accessToken) }
 * ```
 */
class GitHubAuth(
    private val config: Config,
    private val store: TokenStore,
    private val http: HttpClient,
    private val github: GitHubApi,
    private val now: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private val log = LoggerFactory.getLogger(GitHubAuth::class.java)
    private val refreshLocks = ConcurrentHashMap<Long, Mutex>()
    private val random = SecureRandom()

    fun authorizeUrl(state: String): String = URLBuilder("https://github.com/login/oauth/authorize").apply {
        parameters.append("client_id", config.githubClientId)
        parameters.append("redirect_uri", config.callbackUrl)
        parameters.append("state", state)
    }.buildString()

    /** Exchanges the code from the callback for tokens, saves them and returns who signed in. */
    suspend fun completeSignIn(code: String): SignIn {
        val t = tokenRequest("code" to code, "redirect_uri" to config.callbackUrl)
        check(t.error == null) { "GitHub refused the sign-in code: ${t.error}" }
        val viewer = github.viewer(checkNotNull(t.accessToken))
        // Keep the sign-in ID while the user stays signed in, so other browsers stay signed in too.
        val signInId = store.user(viewer.id)?.signInId ?: ByteArray(16).also(random::nextBytes).toHex()
        store.putUser(t.toUserTokens(viewer.id, viewer.person.username, signInId))
        log.info("Signed in {} ({})", viewer.person.username, viewer.id)
        return SignIn(viewer.id, signInId)
    }

    /**
     * Runs [work] with the signed-in user and a current access token. Throws [NotSignedIn]
     * if they've signed out since, or if GitHub rejects the token, in which case the user's
     * tokens are deleted.
     */
    suspend fun <T> asUser(signIn: SignIn?, work: suspend (UserTokens) -> T): T {
        val userId = signIn?.takeIf { store.user(it.userId)?.signInId == it.signInId }?.userId
            ?: throw NotSignedIn("Not signed in")
        val tokens = freshTokens(userId)
        try {
            return work(tokens)
        } catch (e: NotSignedIn) {
            // GitHub no longer accepts the token: the user revoked otoscope, or it was reset.
            forget(userId)
            throw e
        }
    }

    /** Signs the user out everywhere: revokes the token on GitHub and deletes it here. */
    suspend fun signOut(signIn: SignIn?) {
        val tokens = signIn?.let { store.user(it.userId) }?.takeIf { it.signInId == signIn.signInId } ?: return
        store.deleteUser(tokens.userId)
        runCatching {
            http.delete("https://api.github.com/applications/${config.githubClientId}/token") {
                basicAuth(config.githubClientId, config.githubClientSecret)
                header("Accept", "application/vnd.github+json")
                contentType(ContentType.Application.Json)
                setBody(mapOf("access_token" to tokens.accessToken))
            }
        }.onFailure { log.warn("Couldn't revoke token on GitHub: {}", it.message) }
        log.info("Signed out {}", tokens.login)
    }

    /** Deletes the user's tokens and sessions, e.g. when they revoke otoscope on GitHub. */
    suspend fun forget(userId: Long) {
        store.deleteUser(userId)
        log.info("Deleted tokens for user {}", userId)
    }

    /** The user's tokens, refreshed first if the access token is close to expiring. */
    private suspend fun freshTokens(userId: Long): UserTokens = refreshLocks.getOrPut(userId) { Mutex() }.withLock {
        val current = store.user(userId) ?: throw NotSignedIn("No tokens for user $userId")
        if (current.accessExpiresAt - now() > REFRESH_MARGIN_SECONDS) return current
        if (current.refreshExpiresAt <= now()) {
            forget(userId)
            throw NotSignedIn("Refresh token expired")
        }
        val t = tokenRequest("grant_type" to "refresh_token", "refresh_token" to current.refreshToken)
        if (t.error != null) {
            if (t.error == "bad_refresh_token") forget(userId)
            throw NotSignedIn("Refresh failed: ${t.error}")
        }
        t.toUserTokens(current.userId, current.login, current.signInId).also { store.putUser(it); log.info("Refreshed tokens for {}", current.login) }
    }

    private suspend fun tokenRequest(vararg extra: Pair<String, String>): TokenResponse = http.submitForm(
        "https://github.com/login/oauth/access_token",
        parameters {
            append("client_id", config.githubClientId)
            append("client_secret", config.githubClientSecret)
            extra.forEach { (k, v) -> append(k, v) }
        },
    ) { header("Accept", "application/json") }.body()

    private fun TokenResponse.toUserTokens(userId: Long, login: String, signInId: String) = UserTokens(
        userId = userId,
        login = login,
        accessToken = checkNotNull(accessToken) { "GitHub sent no access_token" },
        // The App has "Expire user authorization tokens" on, so GitHub always sends both expiries.
        accessExpiresAt = now() + checkNotNull(expiresIn) { "GitHub sent no expires_in; is token expiry off in the App settings?" },
        refreshToken = checkNotNull(refreshToken) { "GitHub sent no refresh_token" },
        refreshExpiresAt = now() + checkNotNull(refreshTokenExpiresIn) { "GitHub sent no refresh_token_expires_in" },
        signInId = signInId,
    )

    /** GitHub's answer from the token endpoint: tokens, or an error code. */
    @Serializable
    private data class TokenResponse(
        @SerialName("access_token") val accessToken: String? = null,
        @SerialName("expires_in") val expiresIn: Long? = null,
        @SerialName("refresh_token") val refreshToken: String? = null,
        @SerialName("refresh_token_expires_in") val refreshTokenExpiresIn: Long? = null,
        val error: String? = null,
    )

    private companion object {
        const val REFRESH_MARGIN_SECONDS = 300L
    }
}

/** Who a browser is signed in as. Kept in the signed session cookie, so the server stores no sessions. */
@Serializable
data class SignIn(val userId: Long, val signInId: String)

/** Answered as 401: the browser isn't signed in, or GitHub no longer accepts the user's tokens. */
class NotSignedIn(message: String) : Exception(message)

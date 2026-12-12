package otoscope

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.basicAuth
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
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
import java.util.concurrent.ConcurrentHashMap

@Serializable
private data class TokenResponse(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("expires_in") val expiresIn: Long? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("refresh_token_expires_in") val refreshTokenExpiresIn: Long? = null,
    val error: String? = null,
    @SerialName("error_description") val errorDescription: String? = null,
)

@Serializable
private data class GitHubUser(val id: Long, val login: String)

/** The user isn't signed in, or GitHub no longer accepts their tokens. */
class NotSignedIn(message: String) : Exception(message)

/**
 * Signs users in to the GitHub App and keeps their tokens fresh.
 * Access tokens last 8 hours and refresh tokens 6 months
 * (https://docs.github.com/en/apps/creating-github-apps/authenticating-with-a-github-app/refreshing-user-access-tokens).
 *
 * ```
 * redirect(auth.authorizeUrl(state))      // send the browser to GitHub
 * val user = auth.completeSignIn(code)    // on the callback
 * val token = auth.accessToken(user.userId).accessToken
 * ```
 */
class GitHubAuth(
    private val config: Config,
    private val store: TokenStore,
    private val http: HttpClient,
    private val now: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private val log = LoggerFactory.getLogger(GitHubAuth::class.java)
    private val refreshLocks = ConcurrentHashMap<Long, Mutex>()

    fun authorizeUrl(state: String): String = URLBuilder("https://github.com/login/oauth/authorize").apply {
        parameters.append("client_id", config.githubClientId)
        parameters.append("redirect_uri", config.callbackUrl)
        parameters.append("state", state)
    }.buildString()

    /** Exchanges the code from the callback for tokens, saves them and returns the user. */
    suspend fun completeSignIn(code: String): UserTokens {
        val t = tokenRequest("code" to code, "redirect_uri" to config.callbackUrl)
        val user: GitHubUser = http.get("https://api.github.com/user") {
            bearerAuth(t.accessToken!!)
            header("Accept", "application/vnd.github+json")
        }.body()
        val tokens = t.toUserTokens(user.id, user.login)
        store.putUser(tokens)
        log.info("Signed in {} ({})", user.login, user.id)
        return tokens
    }

    /** A current access token for the user, refreshed first if it's close to expiring. */
    suspend fun accessToken(userId: Long): UserTokens {
        val current = store.user(userId) ?: throw NotSignedIn("No tokens for user $userId")
        if (current.accessExpiresAt - now() > REFRESH_MARGIN_SECONDS) return current
        return refresh(userId)
    }

    /** Refreshes every user's tokens that expire within the next hour. Run on a timer. */
    suspend fun refreshExpiring() {
        for (u in store.allUsers()) {
            if (u.accessExpiresAt - now() < 3600) {
                runCatching { refresh(u.userId) }.onFailure { log.warn("Refresh failed for {}: {}", u.login, it.message) }
            }
        }
    }

    private suspend fun refresh(userId: Long): UserTokens = refreshLocks.getOrPut(userId) { Mutex() }.withLock {
        val current = store.user(userId) ?: throw NotSignedIn("No tokens for user $userId")
        if (current.accessExpiresAt - now() > REFRESH_MARGIN_SECONDS) return current
        if (current.refreshExpiresAt <= now()) {
            store.deleteUser(userId)
            throw NotSignedIn("Refresh token expired")
        }
        val t = try {
            tokenRequest("grant_type" to "refresh_token", "refresh_token" to current.refreshToken)
        } catch (e: TokenError) {
            if (e.code == "bad_refresh_token") store.deleteUser(userId)
            throw NotSignedIn("Refresh failed: ${e.code}")
        }
        t.toUserTokens(current.userId, current.login).also { store.putUser(it); log.info("Refreshed tokens for {}", current.login) }
    }

    /** Signs the user out everywhere: revokes the token on GitHub and deletes it here. */
    suspend fun signOut(userId: Long) {
        val tokens = store.user(userId)
        store.deleteUser(userId)
        if (tokens != null) {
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
    }

    /** The user revoked otoscope on GitHub, or GitHub rejected their token. */
    suspend fun forget(userId: Long) {
        store.deleteUser(userId)
        log.info("Deleted tokens for user {}", userId)
    }

    private class TokenError(val code: String, description: String?) : Exception("$code: $description")

    private suspend fun tokenRequest(vararg extra: Pair<String, String>): TokenResponse {
        val r: TokenResponse = http.submitForm(
            "https://github.com/login/oauth/access_token",
            parameters {
                append("client_id", config.githubClientId)
                append("client_secret", config.githubClientSecret)
                extra.forEach { (k, v) -> append(k, v) }
            },
        ) { header("Accept", "application/json") }.body()
        if (r.error != null || r.accessToken == null) throw TokenError(r.error ?: "no_token", r.errorDescription)
        return r
    }

    // The App has "Expire user authorization tokens" on, so GitHub always sends both expiries.
    private fun TokenResponse.toUserTokens(userId: Long, login: String) = UserTokens(
        userId = userId,
        login = login,
        accessToken = accessToken!!,
        accessExpiresAt = now() + checkNotNull(expiresIn) { "GitHub sent no expires_in; is token expiry off in the App settings?" },
        refreshToken = checkNotNull(refreshToken) { "GitHub sent no refresh_token" },
        refreshExpiresAt = now() + checkNotNull(refreshTokenExpiresIn) { "GitHub sent no refresh_token_expires_in" },
    )

    private companion object {
        const val REFRESH_MARGIN_SECONDS = 300L
    }
}


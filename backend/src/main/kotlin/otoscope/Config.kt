package otoscope

import java.nio.file.Path
import java.util.Base64

/**
 * Settings read from the environment. Secrets come from Fly secrets.
 *
 * ```
 * val config = Config.fromEnv()
 * ```
 */
data class Config(
    val publicUrl: String,
    val port: Int,
    val dataDir: Path,
    /** The built web app, served at `/`. Unset when running the backend on its own. */
    val webDir: Path?,
    val githubClientId: String,
    val githubClientSecret: String,
    /** Shared with GitHub to sign webhooks. */
    val webhookSecret: String,
    /** Signs the session cookie. */
    val sessionKey: ByteArray,
    /** AES-256 key for the token file. */
    val tokenKey: ByteArray,
) {
    val secureCookies
        get() = publicUrl.startsWith("https://")

    val callbackUrl
        get() = "$publicUrl/auth/callback"

    companion object {
        fun fromEnv(env: Map<String, String> = System.getenv()): Config {
            fun need(name: String) =
                env[name]?.takeIf { it.isNotBlank() } ?: error("Missing environment variable $name")
            fun key(name: String) =
                Base64.getDecoder().decode(need(name)).also {
                    require(it.size == 32) {
                        "$name must be 32 bytes, base64-encoded (openssl rand -base64 32)"
                    }
                }
            return Config(
                publicUrl = need("PUBLIC_URL").trimEnd('/'),
                port = env["PORT"]?.toInt() ?: 8080,
                dataDir = Path.of(env["DATA_DIR"] ?: "/data"),
                webDir = env["WEB_DIR"]?.let(Path::of),
                githubClientId = env["GITHUB_CLIENT_ID"] ?: "Iv23liQfDk9BkME5xHIo",
                githubClientSecret = need("GITHUB_CLIENT_SECRET"),
                webhookSecret = need("GITHUB_WEBHOOK_SECRET"),
                sessionKey = key("SESSION_KEY"),
                tokenKey = key("TOKEN_KEY"),
            )
        }
    }
}

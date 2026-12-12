package otoscope

import java.nio.file.Path

/**
 * Settings read from the environment.
 *
 * ```
 * val config = Config.fromEnv()
 * ```
 */
data class Config(
    val port: Int,
    /** The built web app, served at `/`. Unset when running the backend on its own. */
    val webDir: Path?,
) {
    companion object {
        fun fromEnv(env: Map<String, String> = System.getenv()) = Config(
            port = env["PORT"]?.toInt() ?: 8080,
            webDir = env["WEB_DIR"]?.let(Path::of),
        )
    }
}

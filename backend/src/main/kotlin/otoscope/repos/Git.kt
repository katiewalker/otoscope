package otoscope.repos

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext

/**
 * Runs the git command-line tool and returns what it prints.
 *
 * ```
 * val head = git.run(listOf("--git-dir=repo.git", "rev-parse", "HEAD"))
 * ```
 */
class Git(
    /** Added to the environment of every command. */
    private val baseEnvironment: Map<String, String> = emptyMap(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    /**
     * Throws [GitFailedException] if git exits with an error. [environment] is added to otoscope's
     * own and the base environment.
     */
    suspend fun run(args: List<String>, environment: Map<String, String> = emptyMap()): String =
        withContext(dispatcher) {
            val process =
                ProcessBuilder(listOf("git") + args)
                    .apply { environment().putAll(baseEnvironment + environment) }
                    .start()
            try {
                process.outputStream.close()
                // Read both streams at once, or git blocks once one pipe fills.
                val errorOutput = async { process.errorStream.readBytes().decodeToString() }
                val output = process.inputStream.readBytes().decodeToString()
                val exitCode = process.waitFor()
                val errorMessage = errorOutput.await()
                if (exitCode != 0) {
                    throw GitFailedException(
                        "git ${args.joinToString(" ")} exited with $exitCode: $errorMessage",
                    )
                }
                output
            } finally {
                process.destroy()
            }
        }
}

/** Git exited with an error. */
class GitFailedException(message: String) : IllegalStateException(message)

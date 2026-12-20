package otoscope.repos

import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The backend's bare copy of one repo, downloaded without file contents (git fetches those the
 * first time they're read). It only ever fetches, so it can't get ahead of GitHub.
 *
 * ```
 * copy.fetchPullRequest(number = 12, baseBranch = "main")
 * ```
 */
class RepoCopy(
    private val directory: Path,
    private val remoteUrl: String,
    /** The user's, which needs the GitHub App's Contents permission. */
    private val accessToken: String,
    private val fetchLock: Mutex = Mutex(),
    private val git: Git = Git(),
) {
    /**
     * Downloads the pull request's commits and the base branch, cloning the repo first if this is
     * the first call. Git needs the GitHub App's Contents permission to read
     * (https://docs.github.com/en/apps/creating-github-apps/registering-a-github-app/choosing-permissions-for-a-github-app).
     */
    suspend fun fetchPullRequest(number: Int, baseBranch: String) {
        val environment = gitHubEnvironment()
        fetchLock.withLock {
            if (Files.notExists(directory)) {
                Files.createDirectories(directory.parent)
                git.run(
                    listOf("clone", "--bare", "--filter=blob:none", "--quiet", remoteUrl) +
                        directory.toString(),
                    environment,
                )
            }
            git.run(
                listOf(
                    "--git-dir=$directory",
                    "fetch",
                    "--quiet",
                    "--filter=blob:none",
                    "origin",
                    "+refs/pull/$number/head:refs/pull/$number/head",
                    "+refs/heads/$baseBranch:refs/heads/$baseBranch",
                ),
                environment,
            )
        }
    }

    /** The commit where [first] and [second] last had the same ancestor. */
    suspend fun mergeBase(first: String, second: String): String =
        read(listOf("merge-base", first, second)).trim()

    /** The commit's parents, more than one for a merge. */
    suspend fun parents(commit: String): List<String> =
        read(listOf("rev-list", "--parents", "--max-count=1", commit)).trim().split(' ').drop(1)

    /** Exactly what changed from [from] to [to], whatever happened in between. */
    suspend fun diff(from: String, to: String): List<FileDiff> {
        val diffArguments = listOf("diff", "-M", "--no-ext-diff", "--no-textconv", from, to)
        val rawOutput = read(diffArguments + listOf("--raw", "-z"))
        val patchOutput = read(diffArguments + listOf("--patch", "--no-color"))
        return FileDiff.parse(rawOutput, patchOutput)
    }

    /**
     * Lines [firstLine] to [lastLine] of the file, counting from 1; fewer if the file ends. Null if
     * the copy has no such commit, or the commit has no such file.
     */
    suspend fun fileLines(
        commit: String,
        path: String,
        firstLine: Int,
        lastLine: Int,
    ): List<String>? = fileLines(commit, path)?.drop(firstLine - 1)?.take(lastLine - firstLine + 1)

    /** How many lines the file has, or null as for [fileLines]. */
    suspend fun lineCount(commit: String, path: String): Int? = fileLines(commit, path)?.size

    private suspend fun fileLines(commit: String, path: String): List<String>? {
        // Listing only needs the commit's trees, which the copy has, so a failure means that the
        // commit is missing, not that the network is down.
        val listing = runCatching {
            read(
                listOf("--literal-pathspecs", "ls-tree", "--format=%(objecttype)", commit) +
                    listOf("--", path),
            )
        }
        val objectType = listing.getOrNull() ?: return null
        if (objectType.trim() != "blob") return null
        val contents = read(listOf("show", "$commit:$path"))
        return if (contents.isEmpty()) emptyList() else contents.removeSuffix("\n").split('\n')
    }

    // Reading may download file contents that aren't in the copy yet, which needs the token.
    private suspend fun read(args: List<String>): String =
        git.run(listOf("--git-dir=$directory") + args, gitHubEnvironment())

    private fun gitHubEnvironment(): Map<String, String> {
        // The token goes in the environment, not the arguments, so it isn't visible to other
        // processes.
        val encoded =
            Base64.getEncoder().encodeToString("x-access-token:$accessToken".toByteArray())
        return mapOf(
            "GIT_TERMINAL_PROMPT" to "0",
            "GIT_CONFIG_COUNT" to "1",
            "GIT_CONFIG_KEY_0" to "http.https://github.com/.extraHeader",
            "GIT_CONFIG_VALUE_0" to "Authorization: Basic $encoded",
        )
    }
}

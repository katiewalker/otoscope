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
 * copy.fetchPullRequest(access, number = 12, baseBranch = "main")
 * ```
 */
class RepoCopy(
    private val repository: String,
    private val directory: Path,
    private val remoteUrl: String,
    private val git: Git = Git(),
) {
    private val fetchLock = Mutex()

    /**
     * Downloads the pull request's commits and the base branch, cloning the repo first if this is
     * the first call. The user's token needs the GitHub App's Contents permission
     * (https://docs.github.com/en/apps/creating-github-apps/registering-a-github-app/choosing-permissions-for-a-github-app).
     */
    suspend fun fetchPullRequest(access: RepoReadAccess, number: Int, baseBranch: String) {
        val environment = credentials(access)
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
    suspend fun mergeBase(access: RepoReadAccess, first: String, second: String): String =
        read(access, listOf("merge-base", first, second)).trim()

    /** The commit's parents, more than one for a merge. */
    suspend fun parents(access: RepoReadAccess, commit: String): List<String> =
        read(access, listOf("rev-list", "--parents", "--max-count=1", commit))
            .trim()
            .split(' ')
            .drop(1)

    /** Exactly what changed from [from] to [to], whatever happened in between. */
    suspend fun diff(access: RepoReadAccess, from: String, to: String): List<FileDiff> {
        val diffArguments = listOf("diff", "-M", "--no-ext-diff", "--no-textconv", from, to)
        val rawOutput = read(access, diffArguments + listOf("--raw", "-z"))
        val patchOutput = read(access, diffArguments + listOf("--patch", "--no-color"))
        return FileDiff.parse(rawOutput, patchOutput)
    }

    /** Lines [firstLine] to [lastLine] of the file, counting from 1; fewer if the file ends. */
    suspend fun fileLines(
        access: RepoReadAccess,
        commit: String,
        path: String,
        firstLine: Int,
        lastLine: Int,
    ): List<String> =
        fileLines(access, commit, path).drop(firstLine - 1).take(lastLine - firstLine + 1)

    suspend fun lineCount(access: RepoReadAccess, commit: String, path: String): Int =
        fileLines(access, commit, path).size

    private suspend fun fileLines(
        access: RepoReadAccess,
        commit: String,
        path: String,
    ): List<String> =
        read(access, listOf("show", "$commit:$path")).let { contents ->
            if (contents.isEmpty()) emptyList() else contents.removeSuffix("\n").split('\n')
        }

    // Reading may download file contents that aren't in the copy yet, which needs the token.
    private suspend fun read(access: RepoReadAccess, args: List<String>): String =
        git.run(listOf("--git-dir=$directory") + args, credentials(access))

    private fun credentials(access: RepoReadAccess): Map<String, String> {
        require(access.repository == repository) {
            "Access to ${access.repository} doesn't cover $repository"
        }
        // The token goes in the environment, not the arguments, so it isn't visible to other
        // processes.
        val encoded =
            Base64.getEncoder().encodeToString("x-access-token:${access.accessToken}".toByteArray())
        return mapOf(
            "GIT_TERMINAL_PROMPT" to "0",
            "GIT_CONFIG_COUNT" to "1",
            "GIT_CONFIG_KEY_0" to "http.https://github.com/.extraHeader",
            "GIT_CONFIG_VALUE_0" to "Authorization: Basic $encoded",
        )
    }
}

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
        require(access.repository == repository) {
            "Access to ${access.repository} doesn't cover $repository"
        }
        // The token goes in the environment, not the arguments, so it isn't visible to other
        // processes.
        val credentials =
            Base64.getEncoder().encodeToString("x-access-token:${access.accessToken}".toByteArray())
        val environment =
            mapOf(
                "GIT_TERMINAL_PROMPT" to "0",
                "GIT_CONFIG_COUNT" to "1",
                "GIT_CONFIG_KEY_0" to "http.https://github.com/.extraHeader",
                "GIT_CONFIG_VALUE_0" to "Authorization: Basic $credentials",
            )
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
}

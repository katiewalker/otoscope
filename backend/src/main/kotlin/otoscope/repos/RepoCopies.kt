package otoscope.repos

import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import otoscope.GitHubApi

/**
 * Hands out the backend's copy of a repo to a user GitHub says can read it, so what a copy serves
 * is never served to someone who can't. Create a single instance for the whole backend and share it
 * between requests: it is thread-safe, and the copies it hands out for a repo share one lock, so
 * two fetches never run on the repo at once.
 *
 * ```
 * val copy = copies.fetchCopy(accessToken, "acme", "widgets") ?: throw NotFoundException()
 * copy.fetchPullRequest(number = 12, baseBranch = "main")
 * ```
 */
class RepoCopies(
    private val directory: Path,
    private val github: GitHubApi,
    private val git: Git = Git(),
    private val remoteUrl: (String) -> String = GITHUB_REMOTE,
) {
    private val fetchLocks = ConcurrentHashMap<String, Mutex>()

    /**
     * The repo's copy, reading as the user, or null if the repo doesn't exist or the user can't see
     * it.
     */
    suspend fun fetchCopy(accessToken: String, owner: String, repo: String): RepoCopy? {
        // This is the access check: GitHub only shows the repo to a user who can read it.
        val fullName = github.fetchRepositoryFullName(accessToken, owner, repo) ?: return null
        require(NAME.matches(fullName)) { "Not a repo name: $fullName" }
        return RepoCopy(
            directory = directory.resolve("$fullName.git"),
            remoteUrl = remoteUrl(fullName),
            accessToken = accessToken,
            fetchLock = fetchLocks.computeIfAbsent(fullName) { Mutex() },
            git = git,
        )
    }

    companion object {
        /** Where GitHub keeps a repo, given its `owner/name`. */
        val GITHUB_REMOTE: (String) -> String = { "https://github.com/$it.git" }

        private val NAME = Regex("""[\w-][\w.-]*/[\w-][\w.-]*""")
    }
}

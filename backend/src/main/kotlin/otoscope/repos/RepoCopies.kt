package otoscope.repos

import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * Keeps one [RepoCopy] per GitHub repo under the data directory. Create a single instance for the
 * whole backend and share it between requests: it is thread-safe, and it hands every caller the
 * same [RepoCopy] for a repo, so that copy's lock stops two fetches running on the repo at once.
 *
 * Only a user who GitHub says can read the repo gets its copy, so what a copy serves is never
 * served to someone who can't read the repo.
 *
 * ```
 * copies.forRepository(access).fetchPullRequest(access, 12, "main")
 * ```
 */
class RepoCopies(
    private val directory: Path,
    private val git: Git = Git(),
    private val remoteUrl: (String) -> String = { "https://github.com/$it.git" },
) {
    private val copies = ConcurrentHashMap<String, RepoCopy>()

    fun forRepository(access: RepoReadAccess): RepoCopy {
        val fullName = access.repository
        require(NAME.matches(fullName)) { "Not a repo name: $fullName" }
        return copies.computeIfAbsent(fullName) {
            RepoCopy(fullName, directory.resolve("$fullName.git"), remoteUrl(fullName), git)
        }
    }

    private companion object {
        val NAME = Regex("""[\w-][\w.-]*/[\w-][\w.-]*""")
    }
}

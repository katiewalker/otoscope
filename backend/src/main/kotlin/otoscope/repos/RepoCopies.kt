package otoscope.repos

import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * Keeps one [RepoCopy] per GitHub repo under the data directory. Create a single instance for the
 * whole backend and share it between requests: it is thread-safe, and it hands every caller the
 * same [RepoCopy] for a repo, so that copy's lock stops two fetches running on the repo at once.
 *
 * The copies hold every user's repos together, so they don't check who is asking. Whatever serves a
 * copy's contents to a user must first ask GitHub, as that user, whether they can read the repo.
 *
 * ```
 * copies.forRepository("acme/widgets").fetchPullRequest(accessToken, 12, "main")
 * ```
 */
class RepoCopies(
    private val directory: Path,
    private val git: Git = Git(),
    private val remoteUrl: (String) -> String = { "https://github.com/$it.git" },
) {
    private val copies = ConcurrentHashMap<String, RepoCopy>()

    /** [fullName] is `owner/name`. */
    fun forRepository(fullName: String): RepoCopy {
        require(NAME.matches(fullName)) { "Not a repo name: $fullName" }
        return copies.computeIfAbsent(fullName) {
            RepoCopy(directory.resolve("$fullName.git"), remoteUrl(fullName), git)
        }
    }

    private companion object {
        val NAME = Regex("""[\w-][\w.-]*/[\w-][\w.-]*""")
    }
}

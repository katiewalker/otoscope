package otoscope.repos

/**
 * Proof that GitHub let a user read a repo, which the copy of the repo requires before it fetches
 * or reads anything. Only `GitHubApi.fetchRepoReadAccess` makes one.
 *
 * ```
 * val access = github.fetchRepoReadAccess(accessToken, "acme", "widgets") ?: throw NotFoundException()
 * copies.forRepository(access).diff(access, from, to)
 * ```
 */
class RepoReadAccess(
    /** `owner/name`, as GitHub spells it. */
    val repository: String,
    /** The user's token, which git also needs to download file contents. */
    val accessToken: String,
)

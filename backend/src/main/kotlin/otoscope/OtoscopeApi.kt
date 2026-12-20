package otoscope

import io.ktor.http.Parameters
import io.ktor.server.plugins.NotFoundException
import io.ktor.server.util.getOrFail
import io.ktor.sse.ServerSentEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import otoscope.api.model.ChangeListRemoved
import otoscope.api.model.ChangeListUpdated
import otoscope.api.model.GetChangeListResponse
import otoscope.api.model.GetViewerResponse
import otoscope.api.model.ListChangeListsResponse
import otoscope.repos.RepoCopies
import otoscope.types.ChangeListBranch
import otoscope.types.ChangeListId
import otoscope.webhooks.ChangeBus
import otoscope.webhooks.ChangeKind
import otoscope.webhooks.WatchEvent

/**
 * Answers otoscope's API calls for a signed-in user, from what [GitHubApi] fetches. Throws Ktor's
 * BadRequestException for missing or malformed parameters and NotFoundException for a CL the user
 * can't see.
 *
 * ```
 * val api = OtoscopeApi(github)
 * val response = api.getChangeList(user, call.request.queryParameters)
 * ```
 */
class OtoscopeApi(
    private val github: GitHubApi,
    private val copies: RepoCopies,
    private val auth: GitHubAuth,
    private val bus: ChangeBus,
) {
    private val json = Json { explicitNulls = false }

    suspend fun getViewer(user: UserTokens) =
        GetViewerResponse(viewer = github.viewer(user.accessToken).user.toPerson())

    suspend fun listChangeLists(user: UserTokens, parameters: Parameters): ListChangeListsResponse {
        val page = github.listChangeLists(user, resumeToken = parameters["resumeToken"])
        return ListChangeListsResponse(
            changeLists = page.changeLists.filter { it.isWaitingOnUser() }.map { it.toSummary() },
            resumeToken = page.resumeToken,
            searchLimitReached = page.searchLimitReached,
        )
    }

    suspend fun getChangeList(user: UserTokens, parameters: Parameters): GetChangeListResponse {
        val id =
            ChangeListId(
                parameters.getOrFail("owner"),
                parameters.getOrFail("repo"),
                parameters.getOrFail<Int>("changeListNumber"),
            )
        val details =
            github.fetchChangeList(user, id)
                ?: throw NotFoundException("No CL ${id.owner}/${id.repo}#${id.number}")
        val branch =
            github.fetchChangeListBranch(user, id)
                ?: throw NotFoundException("No CL ${id.owner}/${id.repo}#${id.number}")
        return GetChangeListResponse(
            summary = details.facts.toSummary(),
            descriptionHtml = details.descriptionHtml,
            base = fetchBase(user, id, branch),
            commits = branch.commits.map { it.toCommit() },
            lastReviewed = branch.lastReviewedCommit,
        )
    }

    /** The commit where the CL's branch last joined its base branch. */
    private suspend fun fetchBase(
        user: UserTokens,
        id: ChangeListId,
        branch: ChangeListBranch,
    ): String {
        val copy =
            copies.fetchCopy(user.accessToken, id.owner, id.repo)
                ?: throw NotFoundException("No repo ${id.owner}/${id.repo}")
        // The copy can fall behind if a webhook was lost, so GitHub's commits are the truth.
        if (
            !copy.hasPullRequest(
                id.number,
                branch.baseBranchName,
                branch.headCommit,
                branch.baseBranchTip,
            )
        )
            copy.fetchPullRequest(id.number, branch.baseBranchName)
        return copy.mergeBase(branch.headCommit, branch.baseBranchTip)
    }

    /**
     * The messages of WatchChanges for the user, as Server-Sent Events. Pass the Last-Event-ID
     * header as [lastEventId] when there is one. Throws [NotSignedIn] if the user's tokens end.
     */
    fun watchChanges(signIn: SignIn, lastEventId: String?): Flow<ServerSentEvent> {
        // An ID that isn't a number wasn't sent by this API.
        val watched =
            when {
                lastEventId == null -> bus.watch(lastEventId = null)
                else -> bus.watch(lastEventId.toLongOrNull() ?: Long.MIN_VALUE)
            }
        return watched.map { event ->
            when (event) {
                WatchEvent.ReloadNeeded -> ServerSentEvent(data = "{}", event = "ReloadNeeded")
                is WatchEvent.Changed -> {
                    val id = event.change.id
                    val details =
                        when (event.change.kind) {
                            ChangeKind.CLOSED,
                            ChangeKind.MERGED -> null
                            else -> auth.asUser(signIn) { github.fetchChangeList(it, id) }
                        }
                    val summary =
                        details?.facts?.takeIf { it.userIsReviewer() && it.isWaitingOnUser() }
                    if (summary == null) {
                        ServerSentEvent(
                            data = json.encodeToString(ChangeListRemoved(id.toRef())),
                            event = "ChangeListRemoved",
                            id = event.eventId.toString(),
                        )
                    } else {
                        ServerSentEvent(
                            data = json.encodeToString(ChangeListUpdated(summary.toSummary())),
                            event = "ChangeListUpdated",
                            id = event.eventId.toString(),
                        )
                    }
                }
            }
        }
    }
}

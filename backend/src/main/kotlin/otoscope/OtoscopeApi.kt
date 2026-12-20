package otoscope

import io.ktor.http.Parameters
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.NotFoundException
import io.ktor.server.util.getOrFail
import io.ktor.sse.ServerSentEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import otoscope.api.model.ChangeListRemoved
import otoscope.api.model.ChangeListUpdated
import otoscope.api.model.GetChangeListResponse
import otoscope.api.model.GetDiffResponse
import otoscope.api.model.GetViewerResponse
import otoscope.api.model.ListChangeListsResponse
import otoscope.api.model.ViewKind
import otoscope.repos.FileDiff
import otoscope.repos.RepoCopies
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
    private val auth: GitHubAuth,
    private val bus: ChangeBus,
    private val repoCopies: RepoCopies,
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
        val id = changeListId(parameters)
        val details =
            github.fetchChangeList(user, id)
                ?: throw NotFoundException("No CL ${id.owner}/${id.repo}#${id.number}")
        return GetChangeListResponse(
            summary = details.facts.toSummary(),
            descriptionHtml = details.descriptionHtml,
        )
    }

    suspend fun getDiff(user: UserTokens, parameters: Parameters): GetDiffResponse {
        val id = changeListId(parameters)
        val view = viewKind(parameters)
        if (view != ViewKind.WHOLE_PR)
            throw BadRequestException("${view.value} isn't supported yet")
        val baseBranch = github.fetchBaseBranch(user.accessToken, id)
        val copy = repoCopies.fetchCopy(user.accessToken, id.owner, id.repo)
        if (baseBranch == null || copy == null) {
            throw NotFoundException("No CL ${id.owner}/${id.repo}#${id.number}")
        }
        copy.fetchPullRequest(id.number, baseBranch)
        val head = "refs/pull/${id.number}/head"
        // The branch is kept current by merging its base branch in, so the commit where they last
        // joined leaves out what the base branch changed since the branch began.
        val fileDiffs = copy.diff(from = copy.mergeBase(baseBranch, head), to = head)
        return GetDiffResponse(
            files =
                fileDiffs.map { fileDiff ->
                    val lineCount =
                        if (fileDiff.binary || fileDiff.status == FileDiff.Status.DELETED) 0
                        else copy.lineCount(head, fileDiff.path)
                    fileDiff.toApi(lineCount)
                },
        )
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

    private fun changeListId(parameters: Parameters) =
        ChangeListId(
            parameters.getOrFail("owner"),
            parameters.getOrFail("repo"),
            parameters.getOrFail<Int>("changeListNumber"),
        )

    private fun viewKind(parameters: Parameters): ViewKind {
        val name = parameters.getOrFail("view")
        return ViewKind.entries.firstOrNull { it.value == name }
            ?: throw BadRequestException("Not a view: $name")
    }
}

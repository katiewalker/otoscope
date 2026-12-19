package otoscope

import io.ktor.http.Parameters
import io.ktor.server.plugins.NotFoundException
import io.ktor.server.util.getOrFail
import otoscope.api.model.ChangeListRef
import otoscope.api.model.GetChangeListResponse
import otoscope.api.model.GetViewerResponse
import otoscope.api.model.ListChangeListsResponse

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
class OtoscopeApi(private val github: GitHubApi) {
    suspend fun getViewer(user: UserTokens) =
        GetViewerResponse(viewer = github.viewer(user.accessToken).person)

    suspend fun listChangeLists(user: UserTokens, parameters: Parameters): ListChangeListsResponse {
        val page = github.listChangeLists(user, resumeToken = parameters["resumeToken"])
        return ListChangeListsResponse(
            changeLists = page.changeLists.filter { it.isWaitingOnUser() }.map { it.toSummary() },
            resumeToken = page.resumeToken,
            searchLimitReached = page.searchLimitReached,
        )
    }

    suspend fun getChangeList(user: UserTokens, parameters: Parameters): GetChangeListResponse {
        val ref =
            ChangeListRef(
                parameters.getOrFail("owner"),
                parameters.getOrFail("repo"),
                parameters.getOrFail<Int>("changeListNumber"),
            )
        val details =
            github.fetchChangeList(user, ref)
                ?: throw NotFoundException("No CL ${ref.owner}/${ref.repo}#${ref.changeListNumber}")
        return GetChangeListResponse(
            summary = details.facts.toSummary(),
            descriptionHtml = details.descriptionHtml,
        )
    }
}

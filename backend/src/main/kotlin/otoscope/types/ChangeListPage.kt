package otoscope.types

/** One page of the CLs the user is asked to review or has reviewed. */
data class ChangeListPage(
    val changeLists: List<ChangeListFacts>,
    /** Pass back to get the next page. Null on the last page. */
    val resumeToken: String?,
    /** GitHub found more CLs than its search returns, so some can't be listed. */
    val searchLimitReached: Boolean,
)

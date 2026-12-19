package otoscope.webhooks

/** What happened to a CL. */
enum class ChangeKind {
    OPENED,
    PUSHED,
    CLOSED,
    MERGED,
    REVIEW_REQUESTED,
    REVIEW_SUBMITTED,
    REVIEW_COMMENT_CREATED,
    REVIEW_COMMENT_EDITED,
    THREAD_RESOLVED,
    THREAD_REOPENED,
}

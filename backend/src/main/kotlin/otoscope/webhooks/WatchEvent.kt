package otoscope.webhooks

import java.time.Instant

/** What [ChangeBus.watch] tells a listener. */
sealed interface WatchEvent {
    /** [change] was published at [publishedAt], and is number [eventId] in the order published. */
    data class Changed(val eventId: Long, val publishedAt: Instant, val change: ChangeListChange) :
        WatchEvent

    /** The listener missed changes that the bus no longer has, so it has to ask again. */
    data object ReloadNeeded : WatchEvent
}

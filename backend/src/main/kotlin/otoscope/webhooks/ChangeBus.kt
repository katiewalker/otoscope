package otoscope.webhooks

import java.time.Clock
import java.time.Duration
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.transformWhile

/**
 * Passes changes to the CLs that signed-in users review from the webhook handler to whoever
 * listens. [changes] shows only what's published while it's collected. [watch] also replays the
 * last few minutes, for a listener that reconnects.
 *
 * ```
 * bus.changes.collect { change -> ... }
 * bus.watch(lastEventId = 7).collect { event -> ... }
 * bus.publish(change)
 * ```
 */
class ChangeBus(private val clock: Clock = Clock.systemUTC()) {
    private val flow =
        MutableSharedFlow<ChangeListChange>(
            extraBufferCapacity = BUFFER,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    private val recentFlow =
        MutableSharedFlow<WatchEvent.Changed>(
            replay = BUFFER,
            extraBufferCapacity = BUFFER,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    // Event IDs count up by one from the start time in milliseconds, so after a restart they're
    // all higher than any ID the listener saw before it.
    private val firstEventId = clock.millis()
    private var nextEventId = firstEventId

    val changes: SharedFlow<ChangeListChange> = flow

    @Synchronized
    fun publish(change: ChangeListChange) {
        flow.tryEmit(change)
        recentFlow.tryEmit(WatchEvent.Changed(nextEventId++, clock.instant(), change))
    }

    /**
     * The changes published after the one with [lastEventId], then each new one. Only the last few
     * minutes are kept, so if some are gone the flow is just [WatchEvent.ReloadNeeded]. Without
     * [lastEventId], it's only the new changes.
     */
    fun watch(lastEventId: Long?): Flow<WatchEvent> {
        val newestEventId = newestEventId()
        if (lastEventId != null && lastEventId !in firstEventId..newestEventId) {
            return flowOf(WatchEvent.ReloadNeeded)
        }
        val oldestKept = clock.instant() - KEPT_FOR
        var expectedEventId = (lastEventId ?: newestEventId) + 1
        return recentFlow.transformWhile { recent ->
            // The replay can start before the point the listener is up to.
            if (recent.eventId < expectedEventId) return@transformWhile true
            val missedSome = recent.eventId != expectedEventId || recent.publishedAt < oldestKept
            emit(if (missedSome) WatchEvent.ReloadNeeded else recent)
            expectedEventId++
            !missedSome
        }
    }

    @Synchronized private fun newestEventId() = nextEventId - 1

    private companion object {
        // A listener that falls this far behind loses the oldest changes.
        const val BUFFER = 256
        val KEPT_FOR: Duration = Duration.ofMinutes(5)
    }
}

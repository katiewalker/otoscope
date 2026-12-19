package otoscope.webhooks

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * Passes changes to the CLs that signed-in users review from the webhook handler to whoever
 * listens. Nothing is kept: a listener sees only the changes published while it collects.
 *
 * ```
 * bus.changes.collect { change -> ... }
 * bus.publish(change)
 * ```
 */
class ChangeBus {
    private val flow =
        MutableSharedFlow<ChangeListChange>(
            extraBufferCapacity = BUFFER,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    val changes: SharedFlow<ChangeListChange> = flow

    fun publish(change: ChangeListChange) {
        flow.tryEmit(change)
    }

    private companion object {
        // A listener that falls this far behind loses the oldest changes.
        const val BUFFER = 256
    }
}

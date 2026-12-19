package otoscope.webhooks

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import otoscope.types.ChangeListId

class ChangeBusTest {
    @Test
    fun `Replay the changes a listener missed, then pass on the new ones`() =
        runBlocking<Unit> {
            val startedAt = clock.millis()
            bus.publish(change(1))
            bus.publish(change(2))
            bus.publish(change(3))

            val watched = bus.watch(lastEventId = startedAt).take(3)
            val events = mutableListOf<WatchEvent>()
            val collecting =
                launch(start = CoroutineStart.UNDISPATCHED) { events.addAll(watched.toList()) }
            bus.publish(change(4))
            collecting.join()

            assertEquals(
                listOf<WatchEvent>(
                    WatchEvent.Changed(startedAt + 1, clock.instant(), change(2)),
                    WatchEvent.Changed(startedAt + 2, clock.instant(), change(3)),
                    WatchEvent.Changed(startedAt + 3, clock.instant(), change(4)),
                ),
                events,
            )
        }

    @Test
    fun `Ask a listener to reload when its last ID is from before a restart`() =
        runBlocking<Unit> {
            bus.publish(change(1))
            val idFromBeforeRestart = clock.millis() - 1

            val events = bus.watch(lastEventId = idFromBeforeRestart).toList()

            assertEquals(listOf(WatchEvent.ReloadNeeded), events)
        }

    @Test
    fun `Ask a listener to reload when the change after its last ID is older than five minutes`() =
        runBlocking<Unit> {
            val startedAt = clock.millis()
            bus.publish(change(1))
            bus.publish(change(2))
            clock.now += Duration.ofMinutes(5).plusSeconds(1)

            val events = bus.watch(lastEventId = startedAt).toList()

            assertEquals(listOf(WatchEvent.ReloadNeeded), events)
        }

    @Test
    fun `Ask a listener to reload when more changes than the bus keeps came after its last ID`() =
        runBlocking<Unit> {
            val startedAt = clock.millis()
            repeat(300) { bus.publish(change(it)) }

            val events = bus.watch(lastEventId = startedAt).toList()

            assertEquals(listOf(WatchEvent.ReloadNeeded), events)
        }

    // Tests publish into this bus, whose clock they move.
    private val clock = MovableClock()
    private val bus = ChangeBus(clock)

    private fun change(number: Int) =
        ChangeListChange(ChangeListId("acme", "widgets", number), ChangeKind.PUSHED)

    private class MovableClock : Clock() {
        var now: Instant = Instant.parse("2026-12-19T00:00:00Z")

        override fun instant() = now

        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId?): Clock = this
    }
}

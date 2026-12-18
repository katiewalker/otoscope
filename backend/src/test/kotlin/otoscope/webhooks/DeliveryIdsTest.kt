package otoscope.webhooks

import kotlin.test.Test
import kotlin.test.assertEquals

class DeliveryIdsTest {
    @Test
    fun `Say a delivery ID is new only the first time it's seen`() {
        val ids = DeliveryIds()

        val results = listOf("d1", "d2", "d1").map { ids.firstTime(it) }

        assertEquals(listOf(true, true, false), results)
    }
}

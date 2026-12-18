package otoscope.webhooks

/** Remembers recent delivery IDs so a replayed webhook is ignored. */
class DeliveryIds {
    // The oldest IDs drop off once this many are held; GitHub redelivers within minutes, not days.
    private val seen =
        object : LinkedHashMap<String, Unit>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?) =
                size > 10_000
        }

    /** True the first time an ID is seen. */
    @Synchronized fun firstTime(id: String): Boolean = seen.put(id, Unit) == null
}

package otoscope.markers

import kotlinx.serialization.Serializable

/** A line of a file, on its old or new side. */
@Serializable
data class MarkerAnchor(val side: MarkerSide, val line: Int) {
    init {
        require(line >= 1) { "line must be at least 1, but was $line" }
    }
}

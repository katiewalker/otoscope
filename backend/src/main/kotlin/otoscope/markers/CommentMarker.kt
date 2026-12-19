package otoscope.markers

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What otoscope stores in a hidden HTML comment at the end of a comment body, because GitHub can't
 * hold it: which columns of the line the comment is about, the selected text, the commit it was
 * written on, where a file-level comment really belongs, and whether sending it resolves the
 * thread.
 *
 * ```
 * val body = CommentMarker(columns = listOf(14, 31), selectedText = "retryCount").appendTo("Rename")
 * val marker = CommentMarker.readFrom(body)
 * ```
 */
@Serializable
data class CommentMarker(
    /** Start (inclusive) and end (exclusive) of the commented part of the line, counted from 0. */
    @SerialName("col") val columns: List<Int>? = null,
    @SerialName("text") val selectedText: String? = null,
    val commit: String? = null,
    /** Where a file-level comment really belongs. */
    val anchor: MarkerAnchor? = null,
    val resolvesThread: Boolean? = null,
) {
    init {
        require(
            columns == null || (columns.size == 2 && 0 <= columns[0] && columns[0] <= columns[1]),
        ) {
            "columns must be [start, end] with 0 <= start <= end, but were $columns"
        }
    }

    /** Returns [body] followed by this marker on its own line. */
    fun appendTo(body: String): String {
        // A JSON string may contain ">", which would end the HTML comment in "-->".
        val json = Json.encodeToString(this).replace(">", "\\u003e")
        return "$body\n\n$MARKER_START$json$MARKER_END"
    }

    /**
     * Drops [columns] that reach past a line of [lineLength] characters, since GitHub users can
     * edit them.
     */
    fun withColumnsWithin(lineLength: Int): CommentMarker =
        if (columns != null && columns[1] > lineLength) copy(columns = null) else this

    companion object {
        private const val MARKER_START = "<!-- otoscope v1 "
        private const val MARKER_END = " -->"
        private val markerAtEnd =
            Regex("""${Regex.escape(MARKER_START)}(\{.*\})${Regex.escape(MARKER_END)}\s*$""")
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * Reads the marker at the end of [commentBody]. A missing or corrupt marker gives an empty
         * marker, which means the comment is about the whole line.
         */
        fun readFrom(commentBody: String): CommentMarker {
            val markerJson =
                markerAtEnd.find(commentBody)?.groupValues?.get(1) ?: return CommentMarker()
            // IllegalArgumentException covers malformed JSON and values that fail validation.
            val marker = runCatching { json.decodeFromString<CommentMarker>(markerJson) }
            return marker.getOrNull() ?: CommentMarker()
        }
    }
}

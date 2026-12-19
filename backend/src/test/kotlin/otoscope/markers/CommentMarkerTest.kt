package otoscope.markers

import kotlin.test.Test
import kotlin.test.assertEquals

class CommentMarkerTest {
    @Test
    fun `Read back every field of a marker written onto a comment`() {
        val marker =
            CommentMarker(
                columns = listOf(14, 31),
                selectedText = "retryCount",
                commit = "abc123",
                anchor = MarkerAnchor(MarkerSide.OLD, 42),
                resolvesThread = true,
            )
        val body = marker.appendTo("Rename this.")

        val readMarker = CommentMarker.readFrom(body)

        assertEquals(marker, readMarker)
    }

    @Test
    fun `Keep the comment text in front of the marker unchanged`() {
        val body = CommentMarker(commit = "abc123").appendTo("Rename this.")

        assertEquals("Rename this.\n\n" + """<!-- otoscope v1 {"commit":"abc123"} -->""", body)
    }

    @Test
    fun `Read a comment with no marker as being about the whole line`() {
        val readMarker = CommentMarker.readFrom("Written on github.com, no marker.")

        assertEquals(CommentMarker(), readMarker)
    }

    @Test
    fun `Read a marker with broken JSON as being about the whole line`() {
        val body = "Text\n\n" + """<!-- otoscope v1 {"col":[1,2 -->"""

        val readMarker = CommentMarker.readFrom(body)

        assertEquals(CommentMarker(), readMarker)
    }

    @Test
    fun `Read a marker from a version this code doesn't know as being about the whole line`() {
        val body = "Text\n\n" + """<!-- otoscope v2 {"commit":"abc123"} -->"""

        val readMarker = CommentMarker.readFrom(body)

        assertEquals(CommentMarker(), readMarker)
    }

    @Test
    fun `Read a marker with reversed columns as being about the whole line`() {
        val body = "Text\n\n" + """<!-- otoscope v1 {"col":[9,3],"commit":"abc123"} -->"""

        val readMarker = CommentMarker.readFrom(body)

        assertEquals(CommentMarker(), readMarker)
    }

    @Test
    fun `Read a marker with a negative column as being about the whole line`() {
        val body = "Text\n\n" + """<!-- otoscope v1 {"col":[-1,3]} -->"""

        val readMarker = CommentMarker.readFrom(body)

        assertEquals(CommentMarker(), readMarker)
    }

    @Test
    fun `Drop columns that reach past the end of the line and keep the rest`() {
        val marker = CommentMarker(columns = listOf(2, 20), commit = "abc123")

        val checkedMarker = marker.withColumnsWithin(lineLength = 10)

        assertEquals(CommentMarker(commit = "abc123"), checkedMarker)
    }

    @Test
    fun `Keep columns that end exactly at the end of the line`() {
        val marker = CommentMarker(columns = listOf(2, 10))

        val checkedMarker = marker.withColumnsWithin(lineLength = 10)

        assertEquals(marker, checkedMarker)
    }

    @Test
    fun `Write selected text containing a comment end so that it can't close the marker early`() {
        val marker = CommentMarker(selectedText = "x --> y\nz")

        val body = marker.appendTo("Text")

        assertEquals(1, Regex("-->").findAll(body).count())
        assertEquals(marker, CommentMarker.readFrom(body))
    }

    @Test
    fun `Read only the marker at the end when the comment quotes another marker`() {
        val quoted = CommentMarker(commit = "quoted").appendTo("Quote")
        val body = CommentMarker(commit = "real").appendTo(quoted)

        val readMarker = CommentMarker.readFrom(body)

        assertEquals("real", readMarker.commit)
    }
}

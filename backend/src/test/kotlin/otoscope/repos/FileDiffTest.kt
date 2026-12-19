package otoscope.repos

import kotlin.test.Test
import kotlin.test.assertEquals
import otoscope.repos.FileDiff.Line.Kind

class FileDiffTest {
    @Test
    fun `Number the lines of a modified file's hunk on each side`() {
        val patch =
            """
            |diff --git a/src/Cart.kt b/src/Cart.kt
            |index 1111111..2222222 100644
            |--- a/src/Cart.kt
            |+++ b/src/Cart.kt
            |@@ -10,3 +10,3 @@ class Cart
            | keep
            |-old total
            |+new total
            |"""
                .trimMargin()

        val fileDiffs = FileDiff.parse(raw("M", "src/Cart.kt"), patch)

        assertEquals(
            listOf(
                FileDiff(
                    path = "src/Cart.kt",
                    oldPath = null,
                    status = FileDiff.Status.MODIFIED,
                    binary = false,
                    additions = 1,
                    deletions = 1,
                    hunks =
                        listOf(
                            FileDiff.Hunk(
                                listOf(
                                    FileDiff.Line(Kind.CONTEXT, "keep", 10, 10),
                                    FileDiff.Line(Kind.REMOVED, "old total", 11, null),
                                    FileDiff.Line(Kind.ADDED, "new total", null, 11),
                                ),
                            ),
                        ),
                ),
            ),
            fileDiffs,
        )
    }

    @Test
    fun `Report a renamed file with its old path and a binary file without hunks`() {
        val patch =
            """
            |diff --git a/old.txt b/new.txt
            |similarity index 100%
            |rename from old.txt
            |rename to new.txt
            |
            |diff --git a/logo.png b/logo.png
            |index 1111111..2222222 100644
            |Binary files a/logo.png and b/logo.png differ
            |"""
                .trimMargin()
        val raw = raw("R100", "old.txt", "new.txt") + raw("M", "logo.png")

        val fileDiffs = FileDiff.parse(raw, patch)

        assertEquals(
            listOf("new.txt" to "old.txt", "logo.png" to null),
            fileDiffs.map { it.path to it.oldPath },
        )
        assertEquals(
            listOf(FileDiff.Status.RENAMED, FileDiff.Status.MODIFIED),
            fileDiffs.map { it.status },
        )
        assertEquals(listOf(false, true), fileDiffs.map { it.binary })
    }

    @Test
    fun `Report no files when nothing changed`() {
        assertEquals(emptyList(), FileDiff.parse(rawOutput = "", patchOutput = ""))
    }

    // One entry of `git diff --raw -z`: the details, then each path, all ending in a NUL.
    private fun raw(status: String, vararg paths: String) =
        ":100644 100644 1111111 2222222 $status\u0000${paths.joinToString("\u0000")}\u0000"
}

package otoscope.repos

/**
 * One file's changes between two commits.
 *
 * ```
 * val fileDiffs = FileDiff.parse(rawOutput = gitDiffRaw, patchOutput = gitDiffPatch)
 * ```
 */
data class FileDiff(
    val path: String,
    /** The path before a rename; null for any other change. */
    val oldPath: String?,
    val status: Status,
    /** A binary file has no [hunks]. */
    val binary: Boolean,
    val additions: Int,
    val deletions: Int,
    val hunks: List<Hunk>,
) {
    enum class Status {
        ADDED,
        DELETED,
        MODIFIED,
        RENAMED,
    }

    data class Hunk(val lines: List<Line>)

    /** A line of a hunk. [oldNumber] is null for an added line, [newNumber] for a removed one. */
    data class Line(
        val kind: Kind,
        val text: String,
        val oldNumber: Int?,
        val newNumber: Int?,
    ) {
        enum class Kind {
            CONTEXT,
            ADDED,
            REMOVED,
        }
    }

    companion object {
        private const val RAW_SEPARATOR = '\u0000'
        private const val FILE_HEADER = "diff --git "
        private val HUNK_HEADER = Regex("""^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@""")

        /**
         * Reads the output of `git diff --raw -z -M` and of `git diff -M` over the same commits,
         * which list the same files in the same order.
         */
        fun parse(rawOutput: String, patchOutput: String): List<FileDiff> {
            val rawFields = rawOutput.split(RAW_SEPARATOR).filter { it.isNotEmpty() }
            val patches =
                patchOutput.split("\n$FILE_HEADER").drop(if (patchOutput.isEmpty()) 1 else 0)
            val fileDiffs = mutableListOf<FileDiff>()
            var field = 0
            while (field < rawFields.size) {
                val statusLetter = rawFields[field].substringAfterLast(' ').first()
                val paths =
                    if (statusLetter == 'R') rawFields.subList(field + 1, field + 3)
                    else rawFields.subList(field + 1, field + 2)
                field += 1 + paths.size
                fileDiffs.add(fromPatch(statusLetter, paths, patches[fileDiffs.size]))
            }
            check(fileDiffs.size == patches.size) {
                "git listed ${fileDiffs.size} files but printed ${patches.size} patches"
            }
            return fileDiffs
        }

        private fun fromPatch(statusLetter: Char, paths: List<String>, patch: String): FileDiff {
            val patchLines = patch.lines()
            val hunkStarts = patchLines.indices.filter { patchLines[it].startsWith("@@") }
            val hunks = hunkStarts.mapIndexed { index, start ->
                val end = hunkStarts.getOrElse(index + 1) { patchLines.size }
                parseHunk(patchLines.subList(start, end))
            }
            val changes = hunks.flatMap { it.lines }.groupingBy { it.kind }.eachCount()
            return FileDiff(
                path = paths.last(),
                oldPath = paths.first().takeIf { statusLetter == 'R' },
                status =
                    when (statusLetter) {
                        'A' -> Status.ADDED
                        'D' -> Status.DELETED
                        'R' -> Status.RENAMED
                        else -> Status.MODIFIED
                    },
                binary = patchLines.any { it.startsWith("Binary files ") },
                additions = changes[Line.Kind.ADDED] ?: 0,
                deletions = changes[Line.Kind.REMOVED] ?: 0,
                hunks = hunks,
            )
        }

        private fun parseHunk(hunkLines: List<String>): Hunk {
            val header =
                checkNotNull(HUNK_HEADER.find(hunkLines.first())) {
                    "Not a hunk header: ${hunkLines.first()}"
                }
            var oldNumber = header.groupValues[1].toInt()
            var newNumber = header.groupValues[2].toInt()
            val lines = mutableListOf<Line>()
            for (text in hunkLines.drop(1)) {
                when (text.firstOrNull()) {
                    ' ' ->
                        lines.add(Line(Line.Kind.CONTEXT, text.drop(1), oldNumber++, newNumber++))
                    '-' -> lines.add(Line(Line.Kind.REMOVED, text.drop(1), oldNumber++, null))
                    '+' -> lines.add(Line(Line.Kind.ADDED, text.drop(1), null, newNumber++))
                    // "\ No newline at end of file" and the empty string after the last newline.
                    else -> Unit
                }
            }
            return Hunk(lines)
        }
    }
}

package otoscope.repos

import otoscope.api.model.FileDiff as ApiFileDiff
import otoscope.api.model.FileStatus
import otoscope.api.model.Hunk as ApiHunk
import otoscope.api.model.Line as ApiLine
import otoscope.api.model.Row as ApiRow

/**
 * One file's changes between two commits.
 *
 * ```
 * val fileDiffs = FileDiff.parse(rawOutput = gitDiffRaw, patchOutput = gitDiffPatch)
 * val response = fileDiffs.first().toApi(lineCount = 120)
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
    /**
     * The file as the API sends it, with each hunk laid out side by side. [lineCount] is how many
     * lines the file has at the diff's later commit.
     */
    fun toApi(lineCount: Int) =
        ApiFileDiff(
            path = path,
            oldPath = oldPath,
            status = FileStatus.valueOf(status.name),
            additions = additions,
            deletions = deletions,
            lineCount = lineCount,
            binary = binary,
            hunks = hunks.map { ApiHunk(it.toRows()) },
        )

    enum class Status {
        ADDED,
        DELETED,
        MODIFIED,
        RENAMED,
    }

    data class Hunk(val lines: List<Line>) {
        /** Pairs each run of removed lines with the added lines that follow it. */
        fun toRows(): List<ApiRow> {
            val rows = mutableListOf<ApiRow>()
            val removed = mutableListOf<Line>()
            val added = mutableListOf<Line>()
            fun addChangedRows() {
                for (index in 0 until maxOf(removed.size, added.size)) {
                    rows.add(
                        ApiRow(
                            changed = true,
                            old = removed.getOrNull(index)?.toOldSide(),
                            new = added.getOrNull(index)?.toNewSide(),
                        ),
                    )
                }
                removed.clear()
                added.clear()
            }
            for (line in lines) {
                when (line.kind) {
                    Line.Kind.CONTEXT -> {
                        addChangedRows()
                        rows.add(
                            ApiRow(
                                changed = false,
                                old = line.toOldSide(),
                                new = line.toNewSide(),
                            ),
                        )
                    }
                    Line.Kind.REMOVED -> {
                        if (added.isNotEmpty()) addChangedRows()
                        removed.add(line)
                    }
                    Line.Kind.ADDED -> added.add(line)
                }
            }
            addChangedRows()
            return rows
        }
    }

    /** A line of a hunk. [oldNumber] is null for an added line, [newNumber] for a removed one. */
    data class Line(
        val kind: Kind,
        val text: String,
        val oldNumber: Int?,
        val newNumber: Int?,
    ) {
        /** The line as the old side of a row shows it. Not for an added line. */
        fun toOldSide() = ApiLine(number = checkNotNull(oldNumber), text = text)

        /** The line as the new side of a row shows it. Not for a removed line. */
        fun toNewSide() = ApiLine(number = checkNotNull(newNumber), text = text)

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

package otoscope.repos

import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlinx.coroutines.runBlocking

/** A throwaway git repo for tests to play the part of GitHub. */
class LocalRepository(val directory: Path) {
    /** Filters only apply to clones through a URL, not through a plain path. */
    val url = directory.toUri().toString()

    init {
        git("init", "--quiet", "--initial-branch=main")
        // Lets a blobless clone of this repo work, as it does against GitHub.
        git("config", "uploadpack.allowFilter", "true")
    }

    /** Commits the files (path to contents) on the current branch and returns the commit ID. */
    fun commit(message: String, files: Map<String, String>): String {
        files.forEach { (path, contents) ->
            val file = directory.resolve(path)
            file.parent.createDirectories()
            file.writeText(contents)
        }
        git("add", "--all")
        git(
            "-c",
            "user.name=sam-author",
            "-c",
            "user.email=sam@example.com",
            "commit",
            "--quiet",
            "--message=$message",
        )
        return git("rev-parse", "HEAD").trim()
    }

    fun git(vararg args: String): String = runBlocking {
        Git().run(listOf("-C", directory.toString()) + args)
    }
}

package otoscope.repos

import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

class RepoCopyReadTest {
    // main:    A --- B
    //           \     \
    // pr:        C --- D (merges main) --- E
    // Git refuses a file:// remote when it downloads missing contents on its own, unlike
    // github.com.
    private val access = RepoReadAccess("acme/widgets", "token_for_test")
    private val git = Git(mapOf("GIT_ALLOW_PROTOCOL" to "file"))
    private val remote = LocalRepository(createTempDirectory())
    private val commitA =
        remote.commit("Add files", mapOf("a.txt" to textOf("one", "two", "three")))
    private val commitC =
        remote.branchCommit("pr", "Edit a", mapOf("a.txt" to textOf("one", "TWO", "three")))
    private val commitB = remote.branchCommit("main", "Edit main", mapOf("m.txt" to "from main\n"))
    private val commitD = remote.merge("pr", "main")
    private val commitE = remote.commit("Add b", mapOf("b.txt" to "bee"))

    @Test
    fun `Find where the branch last joined main`() =
        runBlocking<Unit> {
            val copy = fetchedCopy()

            val base = copy.mergeBase(access, "main", "refs/pull/1/head")

            assertEquals(commitB, base)
        }

    @Test
    fun `List both parents of a merge and none for the first commit`() =
        runBlocking<Unit> {
            val copy = fetchedCopy()

            val mergeParents = copy.parents(access, commitD)
            val firstParents = copy.parents(access, commitA)

            assertEquals(listOf(commitC, commitB), mergeParents)
            assertEquals(emptyList(), firstParents)
        }

    @Test
    fun `Leave out what main changed when diffing from where the branch joined main`() =
        runBlocking<Unit> {
            val copy = fetchedCopy()
            val base = copy.mergeBase(access, "main", "refs/pull/1/head")

            val fileDiffs = copy.diff(access, base, commitE)

            assertEquals(listOf("a.txt", "b.txt"), fileDiffs.map { it.path })
        }

    @Test
    fun `Include what a merge brought in when diffing two commits exactly`() =
        runBlocking<Unit> {
            val copy = fetchedCopy()

            val fileDiffs = copy.diff(access, commitC, commitE)

            assertEquals(
                remote
                    .git("diff", "--numstat", commitC, commitE)
                    .lines()
                    .filter { it.isNotEmpty() }
                    .map {
                        it.split('\t').let { (added, removed, path) ->
                            Triple(path, added.toInt(), removed.toInt())
                        }
                    },
                fileDiffs.map { Triple(it.path, it.additions, it.deletions) },
            )
        }

    @Test
    fun `Read a range of a file's lines and count them`() =
        runBlocking<Unit> {
            val copy = fetchedCopy()

            val lines = copy.fileLines(access, commitE, "a.txt", firstLine = 2, lastLine = 5)
            val lineCount = copy.lineCount(access, commitE, "a.txt")
            val lineCountWithoutFinalNewline = copy.lineCount(access, commitE, "b.txt")

            assertEquals(listOf("TWO", "three"), lines)
            assertEquals(3, lineCount)
            assertEquals(1, lineCountWithoutFinalNewline)
        }

    private fun textOf(vararg lines: String) = lines.joinToString(separator = "\n", postfix = "\n")

    private suspend fun fetchedCopy(): RepoCopy {
        remote.git("update-ref", "refs/pull/1/head", commitE)
        val copyDirectory = createTempDirectory().resolve("acme/widgets.git")
        val copy = RepoCopy("acme/widgets", copyDirectory, remote.url, git)
        copy.fetchPullRequest(access, number = 1, baseBranch = "main")
        return copy
    }
}

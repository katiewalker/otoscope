package otoscope.repos

import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class RepoCopyTest {
    @Test
    fun `Copy the pull request and its base branch on the first fetch`() =
        runBlocking<Unit> {
            val remote = LocalRepository(createTempDirectory())
            val baseCommit = remote.commit("Add readme", mapOf("README.md" to "hello\n"))
            val pullRequestCommit = remote.commit("Add feature", mapOf("feature.txt" to "new\n"))
            remote.git("update-ref", "refs/pull/7/head", pullRequestCommit)
            remote.git("update-ref", "refs/heads/main", baseCommit)
            val copyDirectory = createTempDirectory().resolve("acme/widgets.git")
            val copy = RepoCopy(copyDirectory, remote.url, accessToken = "token_for_test")

            copy.fetchPullRequest(number = 7, baseBranch = "main")

            assertEquals(pullRequestCommit, revision(copyDirectory, "refs/pull/7/head"))
            assertEquals(baseCommit, revision(copyDirectory, "refs/heads/main"))
        }

    @Test
    fun `Leave file contents on GitHub until they are read`() =
        runBlocking<Unit> {
            val remote = LocalRepository(createTempDirectory())
            val commit = remote.commit("Add readme", mapOf("README.md" to "hello\n"))
            remote.git("update-ref", "refs/pull/7/head", commit)
            val copyDirectory = createTempDirectory().resolve("acme/widgets.git")
            val copy = RepoCopy(copyDirectory, remote.url, accessToken = "token_for_test")

            copy.fetchPullRequest(number = 7, baseBranch = "main")

            val missingObjects =
                Git()
                    .run(
                        listOf(
                            "--git-dir=$copyDirectory",
                            "rev-list",
                            "--objects",
                            "--all",
                            "--missing=print",
                        ),
                    )
                    .lines()
                    .filter { it.startsWith("?") }
            assertTrue(missingObjects.isNotEmpty(), "Expected the readme's blob to be missing")
        }

    @Test
    fun `Fetch commits pushed to the pull request after the first fetch`() =
        runBlocking<Unit> {
            val remote = LocalRepository(createTempDirectory())
            val firstCommit = remote.commit("Add readme", mapOf("README.md" to "hello\n"))
            remote.git("update-ref", "refs/pull/7/head", firstCommit)
            val copyDirectory = createTempDirectory().resolve("acme/widgets.git")
            val copy = RepoCopy(copyDirectory, remote.url, accessToken = "token_for_test")
            copy.fetchPullRequest(number = 7, baseBranch = "main")
            val pushedCommit = remote.commit("Fix typo", mapOf("README.md" to "hello!\n"))
            remote.git("update-ref", "refs/pull/7/head", pushedCommit)

            copy.fetchPullRequest(number = 7, baseBranch = "main")

            assertEquals(pushedCommit, revision(copyDirectory, "refs/pull/7/head"))
        }

    @Test
    fun `Say the copy has a pull request only once it has the pull request's newest commit and the base branch's tip`() =
        runBlocking<Unit> {
            val remote = LocalRepository(createTempDirectory())
            val baseTip = remote.commit("Add readme", mapOf("README.md" to "hello\n"))
            val firstCommit = remote.branchCommit("feature", "Add feature", mapOf("a.txt" to "a\n"))
            remote.git("update-ref", "refs/pull/7/head", firstCommit)
            val copy =
                RepoCopy(
                    createTempDirectory().resolve("acme/widgets.git"),
                    remote.url,
                    accessToken = "token_for_test",
                )
            val beforeFirstFetch = copy.hasPullRequest(7, "main", firstCommit, baseTip)
            copy.fetchPullRequest(number = 7, baseBranch = "main")
            val pushedCommit = remote.commit("Fix typo", mapOf("a.txt" to "b\n"))
            remote.git("update-ref", "refs/pull/7/head", pushedCommit)

            val afterFirstFetch = copy.hasPullRequest(7, "main", firstCommit, baseTip)
            val afterPush = copy.hasPullRequest(7, "main", pushedCommit, baseTip)
            val baseMoved = copy.hasPullRequest(7, "main", firstCommit, "newer_tip_of_main")

            assertEquals(
                listOf(false, true, false, false),
                listOf(beforeFirstFetch, afterFirstFetch, afterPush, baseMoved),
            )
        }

    private suspend fun revision(copyDirectory: Path, name: String) =
        Git().run(listOf("--git-dir=$copyDirectory", "rev-parse", name)).trim()
}

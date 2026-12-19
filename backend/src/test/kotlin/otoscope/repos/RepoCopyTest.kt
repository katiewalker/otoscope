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

    private suspend fun revision(copyDirectory: Path, name: String) =
        Git().run(listOf("--git-dir=$copyDirectory", "rev-parse", name)).trim()
}

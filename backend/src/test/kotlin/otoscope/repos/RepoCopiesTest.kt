package otoscope.repos

import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import otoscope.FakeGitHub
import otoscope.GitHubApi

class RepoCopiesTest {
    private val fakeGitHub = FakeGitHub()
    private val copies = RepoCopies(createTempDirectory(), GitHubApi(fakeGitHub.http))

    @Test
    fun `Give the copy of a repo GitHub shows to the user`() =
        runBlocking<Unit> {
            fakeGitHub.repositoryAnswer =
                """{"data":{"repository":{"nameWithOwner":"acme/widgets"}}}"""

            val copy = copies.fetchCopy("token_for_rin", "acme", "widgets")

            assertNotNull(copy)
        }

    @Test
    fun `Give no copy of a repo GitHub hides from the user`() =
        runBlocking<Unit> {
            fakeGitHub.repositoryAnswer =
                """{"data":{"repository":null},"errors":[{"type":"NOT_FOUND","path":["repository"],"message":"Could not resolve to a Repository."}]}"""

            val copy = copies.fetchCopy("token_for_rin", "acme", "private")

            assertNull(copy)
        }

    @Test
    fun `Refuse a repo name that would leave the data directory`() =
        runBlocking<Unit> {
            fakeGitHub.repositoryAnswer =
                """{"data":{"repository":{"nameWithOwner":"../outside/widgets"}}}"""

            val failure = runCatching { copies.fetchCopy("token_for_rin", "acme", "widgets") }

            assertFailsWith<IllegalArgumentException> { failure.getOrThrow() }
        }
}

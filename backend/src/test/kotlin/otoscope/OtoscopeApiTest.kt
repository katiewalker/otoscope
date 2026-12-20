package otoscope

import io.ktor.http.parametersOf
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.NotFoundException
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking
import otoscope.api.model.Line
import otoscope.repos.Git
import otoscope.repos.LocalRepository
import otoscope.repos.RepoCopies
import otoscope.webhooks.ChangeBus

class OtoscopeApiTest {
    private val github = FakeGitHub()
    private val directory = createTempDirectory()
    private val remote = LocalRepository(createTempDirectory())
    private val commit =
        remote.commit(
            "Add widget",
            mapOf(
                "src/widget.txt" to
                    listOf("one", "two", "three").joinToString(separator = "\n", postfix = "\n"),
            ),
        )
    private val user =
        UserTokens(
            userId = 42,
            login = "rin-reviewer",
            accessToken = "token_for_rin",
            accessExpiresAt = 0,
            refreshToken = "refresh_for_rin",
            refreshExpiresAt = 0,
        )

    @Test
    fun `Number the lines from the first one asked for, stopping where the file ends`() =
        runBlocking<Unit> {
            githubShowsRepo()
            val api = apiWithFetchedCopy()

            val response = api.getFileLines(user, fileLinesParameters(firstLine = 2, lastLine = 9))

            assertEquals(listOf(Line(2, "two"), Line(3, "three")), response.lines)
        }

    @Test
    fun `Return the first and last line of a file`() =
        runBlocking<Unit> {
            githubShowsRepo()
            val api = apiWithFetchedCopy()

            val first = api.getFileLines(user, fileLinesParameters(firstLine = 1, lastLine = 1))
            val last = api.getFileLines(user, fileLinesParameters(firstLine = 3, lastLine = 3))

            assertEquals(listOf(Line(1, "one")), first.lines)
            assertEquals(listOf(Line(3, "three")), last.lines)
        }

    @Test
    fun `Return no lines for a range that starts past the end of the file`() =
        runBlocking<Unit> {
            githubShowsRepo()
            val api = apiWithFetchedCopy()

            val response = api.getFileLines(user, fileLinesParameters(firstLine = 4, lastLine = 8))

            assertEquals(emptyList(), response.lines)
        }

    @Test
    fun `Answer not found to a user whose repo GitHub hides from them`() =
        runBlocking<Unit> {
            // FakeGitHub answers "not found" for a repo until the test sets repositoryAnswer.
            val api = apiWithFetchedCopy()

            val failure = runCatching {
                api.getFileLines(user, fileLinesParameters())
            }
                .exceptionOrNull()

            assertFailsWith<NotFoundException> { throw failure!! }
        }

    @Test
    fun `Answer not found for a file the commit doesn't have`() =
        runBlocking<Unit> {
            githubShowsRepo()
            val api = apiWithFetchedCopy()

            val failure = runCatching {
                api.getFileLines(user, fileLinesParameters(path = "src/gadget.txt"))
            }
                .exceptionOrNull()

            assertFailsWith<NotFoundException> { throw failure!! }
        }

    @Test
    fun `Refuse a commit that isn't a full commit ID, such as a git option`() =
        runBlocking<Unit> {
            githubShowsRepo()
            val api = apiWithFetchedCopy()

            val failure = runCatching {
                api.getFileLines(user, fileLinesParameters(commit = "--output=/tmp/x"))
            }
                .exceptionOrNull()

            assertFailsWith<BadRequestException> { throw failure!! }
        }

    @Test
    fun `Refuse a range that ends before it starts or starts before line 1`() =
        runBlocking<Unit> {
            githubShowsRepo()
            val api = apiWithFetchedCopy()

            val backwards = runCatching {
                api.getFileLines(user, fileLinesParameters(firstLine = 3, lastLine = 2))
            }
                .exceptionOrNull()
            val fromZero = runCatching {
                api.getFileLines(user, fileLinesParameters(firstLine = 0, lastLine = 2))
            }
                .exceptionOrNull()

            assertFailsWith<BadRequestException> { throw backwards!! }
            assertFailsWith<BadRequestException> { throw fromZero!! }
        }

    private fun githubShowsRepo() {
        github.repositoryAnswer = """{"data":{"repository":{"nameWithOwner":"acme/widgets"}}}"""
    }

    private fun fileLinesParameters(
        commit: String = this.commit,
        path: String = "src/widget.txt",
        firstLine: Int = 1,
        lastLine: Int = 3,
    ) =
        parametersOf(
            "owner" to listOf("acme"),
            "repo" to listOf("widgets"),
            "changeListNumber" to listOf("1"),
            "commit" to listOf(commit),
            "path" to listOf(path),
            "firstLine" to listOf(firstLine.toString()),
            "lastLine" to listOf(lastLine.toString()),
        )

    private suspend fun apiWithFetchedCopy(): OtoscopeApi {
        // Git refuses a file:// remote when it downloads missing contents, unlike github.com.
        val git = Git(mapOf("GIT_ALLOW_PROTOCOL" to "file"))
        remote.git("update-ref", "refs/pull/1/head", commit)
        val copies =
            RepoCopies(
                directory = directory,
                github = GitHubApi(github.http),
                git = git,
                remoteUrl = { remote.url },
            )
        // Fetching as a user who can read the repo puts the copy where RepoCopies looks for it.
        val setupGitHub = FakeGitHub()
        setupGitHub.repositoryAnswer =
            """{"data":{"repository":{"nameWithOwner":"acme/widgets"}}}"""
        RepoCopies(directory, GitHubApi(setupGitHub.http), git, remoteUrl = { remote.url })
            .fetchCopy(user.accessToken, "acme", "widgets")!!
            .fetchPullRequest(number = 1, baseBranch = "main")
        return OtoscopeApi(GitHubApi(github.http), unusedAuth(), ChangeBus(), copies)
    }

    private fun unusedAuth() =
        GitHubAuth(
            config =
                Config(
                    publicUrl = "http://localhost",
                    port = 0,
                    dataDir = directory,
                    webDir = null,
                    githubClientId = "Iv23test",
                    githubClientSecret = "client-secret",
                    webhookSecret = "webhook-secret",
                    sessionKey = ByteArray(32),
                    tokenKey = ByteArray(32),
                ),
            store = TokenStore(directory.resolve("tokens.enc"), ByteArray(32)),
            http = github.http,
            github = GitHubApi(github.http),
        )
}

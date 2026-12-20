package otoscope.webhooks

import java.nio.file.Files
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import otoscope.Config
import otoscope.FakeGitHub
import otoscope.GitHubApi
import otoscope.GitHubAuth
import otoscope.GitHubJson
import otoscope.GitHubJson.pullRequest
import otoscope.GitHubJson.repositoryPullRequest
import otoscope.TokenStore
import otoscope.repos.Git
import otoscope.repos.LocalRepository
import otoscope.repos.RepoCopies
import otoscope.toHex
import otoscope.types.ChangeListId
import otoscope.types.GitHubUser

class WebhookHandlerTest {
    @Test
    fun `Publish a change to a CL the user is asked to review`() = runBlocking {
        signInUser()
        github.pullRequestAnswer = repositoryPullRequest(sampleCl { reviewRequested = true })

        val changes = changesFrom(pushed())

        assertEquals(listOf(ChangeListChange(CL, ChangeKind.PUSHED)), changes)
    }

    @Test
    fun `Publish a change to a CL the user has reviewed`() = runBlocking {
        signInUser()
        github.pullRequestAnswer =
            repositoryPullRequest(
                sampleCl { userReview = GitHubJson.review(at = "2026-12-02T00:00:00Z") },
            )

        val changes = changesFrom(pushed())

        assertEquals(listOf(ChangeListChange(CL, ChangeKind.PUSHED)), changes)
    }

    @Test
    fun `Fetch the commits pushed to a CL the user reviews before publishing the change`() =
        runBlocking<Unit> {
            signInUser()
            github.pullRequestAnswer = repositoryPullRequest(sampleCl { reviewRequested = true })
            github.repositoryAnswer = """{"data":{"repository":{"nameWithOwner":"acme/widgets"}}}"""
            val base = remote.commit("Add readme", mapOf("README.md" to "hello\n"))
            val pushedCommit = remote.commit("Add gear", mapOf("gear.txt" to "teeth\n"))
            remote.git("update-ref", "refs/pull/7/head", pushedCommit)
            remote.git("update-ref", "refs/heads/main", base)

            val changes = changesFrom(pushed())

            assertEquals(listOf(ChangeListChange(CL, ChangeKind.PUSHED)), changes)
            val copied =
                Git()
                    .run(
                        listOf(
                            "--git-dir=${copyDirectory.resolve("acme/widgets.git")}",
                            "rev-parse",
                            "refs/pull/7/head",
                        ),
                    )
                    .trim()
            assertEquals(pushedCommit, copied)
        }

    @Test
    fun `Publish the change even when the fetch fails`() =
        runBlocking<Unit> {
            signInUser()
            github.pullRequestAnswer = repositoryPullRequest(sampleCl { reviewRequested = true })
            github.repositoryAnswer = """{"data":{"repository":{"nameWithOwner":"acme/widgets"}}}"""
            // The remote has no pull request 7, so git fails.

            val changes = changesFrom(pushed())

            assertEquals(listOf(ChangeListChange(CL, ChangeKind.PUSHED)), changes)
        }

    @Test
    fun `Fetch nothing for a change that is not a push`() =
        runBlocking<Unit> {
            signInUser()
            github.pullRequestAnswer = repositoryPullRequest(sampleCl { reviewRequested = true })
            github.repositoryAnswer = """{"data":{"repository":{"nameWithOwner":"acme/widgets"}}}"""
            val body = pushed().decodeToString().replace("synchronize", "review_requested")

            changesFrom(body.encodeToByteArray())

            assertTrue(copyDirectory.toFile().list().isNullOrEmpty())
        }

    @Test
    fun `Drop a change to a CL no signed-in user reviews`() = runBlocking {
        signInUser()
        github.pullRequestAnswer = repositoryPullRequest(sampleCl())

        val changes = changesFrom(pushed())

        assertEquals(emptyList(), changes)
    }

    @Test
    fun `Drop a change to a CL when nobody is signed in`() = runBlocking {
        val changes = changesFrom(pushed())

        assertEquals(emptyList(), changes)
        assertEquals(emptyList(), github.graphqlRequests)
    }

    @Test
    fun `Drop a webhook with a bad signature, and a repeated delivery ID`() = runBlocking {
        signInUser()
        github.pullRequestAnswer = repositoryPullRequest(sampleCl { reviewRequested = true })
        val body = pushed()

        val results = mutableListOf<WebhookResult>()
        val changes = collectChanges {
            results += handler.handle("pull_request", "d1", sign(body, "wrong-secret"), body)
            results += handler.handle("pull_request", "d2", sign(body, SECRET), body)
            results += handler.handle("pull_request", "d2", sign(body, SECRET), body)
        }

        assertEquals(
            listOf(WebhookResult.BAD_SIGNATURE, WebhookResult.ACCEPTED, WebhookResult.DUPLICATE),
            results,
        )
        assertEquals(1, changes.size)
    }

    // Tests set up what this fake GitHub answers.
    private val github = FakeGitHub()
    private val bus = ChangeBus()
    private val auth =
        GitHubAuth(
            Config(
                publicUrl = "http://localhost",
                port = 0,
                dataDir = Files.createTempDirectory("otoscope"),
                webDir = null,
                githubClientId = "Iv23test",
                githubClientSecret = "client-secret",
                webhookSecret = SECRET,
                sessionKey = ByteArray(32) { 1 },
                tokenKey = ByteArray(32) { 2 },
            ),
            TokenStore(
                Files.createTempDirectory("tokens").resolve("tokens.enc"),
                ByteArray(32) { 2 },
            ),
            github.http,
            GitHubApi(github.http),
        )
    private val remote = LocalRepository(createTempDirectory())
    private val copyDirectory = createTempDirectory()
    private val handler =
        WebhookHandler(
            WebhookVerifier(SECRET),
            auth,
            GitHubApi(github.http),
            bus,
            RepoCopies(copyDirectory, GitHubApi(github.http), remoteUrl = { remote.url }),
        )

    private suspend fun signInUser() {
        github.user = github.user.copy(id = 42, login = "rin-reviewer")
        auth.completeSignIn("code")
    }

    private fun sampleCl(build: GitHubJson.PullRequestBuilder.() -> Unit = {}) =
        pullRequest(
            CL.number,
            "Add a gear",
            GitHubUser("sam-author", "Sam", "https://avatars.example/sam.png"),
            openedAt = "2026-12-01T00:00:00Z",
        ) {
            bodyHtml = "<p>Adds a gear</p>"
            build()
        }

    private fun pushed() =
        """{"action":"synchronize","number":7,"pull_request":{"number":7,"merged":false,"base":{"ref":"main"}},"repository":{"name":"widgets","owner":{"login":"acme"}}}"""
            .encodeToByteArray()

    /** What [handler] publishes while handling a signed `pull_request` delivery of [body]. */
    private suspend fun changesFrom(body: ByteArray) = collectChanges {
        handler.handle("pull_request", "d1", sign(body, SECRET), body)
    }

    /** The changes published on the bus while [action] runs. */
    private suspend fun collectChanges(action: suspend () -> Unit): List<ChangeListChange> =
        coroutineScope {
            val changes = mutableListOf<ChangeListChange>()
            val collecting =
                launch(start = CoroutineStart.UNDISPATCHED) { bus.changes.toList(changes) }
            action()
            yield() // lets the collector receive what was published
            collecting.cancel()
            changes
        }

    private fun sign(body: ByteArray, secret: String): String {
        val mac =
            Mac.getInstance("HmacSHA256").apply {
                init(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
            }
        return "sha256=" + mac.doFinal(body).toHex()
    }

    private companion object {
        const val SECRET = "webhook-secret"
        val CL = ChangeListId("acme", "widgets", 7)
    }
}

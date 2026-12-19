package otoscope.repos

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class GitTest {
    @Test
    fun `Return what git prints`() =
        runBlocking<Unit> {
            val output = Git().run(listOf("version"))

            assertTrue(output.startsWith("git version"), output)
        }

    @Test
    fun `Pass the given environment to git`() =
        runBlocking<Unit> {
            val environment =
                mapOf(
                    "GIT_CONFIG_COUNT" to "1",
                    "GIT_CONFIG_KEY_0" to "a.b",
                    "GIT_CONFIG_VALUE_0" to "from_env",
                )

            val output = Git().run(listOf("config", "--get", "a.b"), environment)

            assertEquals("from_env\n", output)
        }

    @Test
    fun `Fail with git's error message when git exits with an error`() =
        runBlocking<Unit> {
            val failure = runCatching {
                Git().run(listOf("rev-parse", "--verify", "no_such_ref"))
            }
                .exceptionOrNull()

            assertContains(
                assertFailsWith<IllegalStateException> { throw failure!! }.message!!,
                "no_such_ref",
            )
        }
}

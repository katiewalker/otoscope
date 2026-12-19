package otoscope.repos

import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class RepoCopiesTest {
    @Test
    fun `Give the same copy for the same repo every time`() {
        val copies = RepoCopies(createTempDirectory())

        val first = copies.forRepository(RepoReadAccess("acme/widgets", "token_for_rin"))
        val second = copies.forRepository(RepoReadAccess("acme/widgets", "token_for_sam"))

        assertSame(first, second)
    }

    @Test
    fun `Refuse a repo name that would leave the data directory`() {
        val copies = RepoCopies(createTempDirectory())
        val access = RepoReadAccess("../outside/widgets", "token_for_rin")

        val attempt = { copies.forRepository(access) }

        assertFailsWith<IllegalArgumentException> { attempt() }
    }
}

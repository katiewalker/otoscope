package otoscope.repos

import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class RepoCopiesTest {
    @Test
    fun `Give the same copy for the same repo every time`() {
        val copies = RepoCopies(createTempDirectory())

        val first = copies.forRepository("acme/widgets")
        val second = copies.forRepository("acme/widgets")

        assertSame(first, second)
    }

    @Test
    fun `Refuse a repo name that would leave the data directory`() {
        val copies = RepoCopies(createTempDirectory())

        val attempt = { copies.forRepository("../outside/widgets") }

        assertFailsWith<IllegalArgumentException> { attempt() }
    }
}

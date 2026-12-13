package otoscope

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class TokenStoreTest {
    @Test fun `survives a restart and is encrypted on disk`() = runBlocking<Unit> {
        val file = Files.createTempDirectory("tokens").resolve("tokens.enc")
        val store = TokenStore(file, key)
        store.putUser(tokens)

        val bytes = Files.readAllBytes(file).decodeToString(throwOnInvalidSequence = false)
        assertFalse("ghu_secret" in bytes)
        assertEquals(tokens, TokenStore(file, key).user(42))
    }

    @Test fun `deleting a user is saved`() = runBlocking<Unit> {
        val file = Files.createTempDirectory("tokens").resolve("tokens.enc")
        val store = TokenStore(file, key)
        store.putUser(tokens)
        store.deleteUser(42)
        assertNull(store.user(42))
        assertNull(TokenStore(file, key).user(42))
    }

    @Test fun `wrong key can't read the file`() {
        val file = Files.createTempDirectory("tokens").resolve("tokens.enc")
        runBlocking { TokenStore(file, key).putUser(tokens) }
        assertFailsWith<Exception> { TokenStore(file, ByteArray(32)) }
    }

    private val key = ByteArray(32) { it.toByte() }
    private val tokens = UserTokens(42, "rin-reviewer", "ghu_secret", 1000, "ghr_secret", 2000, signInId = "s1")
}

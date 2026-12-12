package otoscope

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class TokenStoreTest {
    private val key = ByteArray(32) { it.toByte() }
    private val tokens = UserTokens(42, "rin-reviewer", "ghu_secret", 1000, "ghr_secret", 2000)

    @Test fun `survives a restart and is encrypted on disk`() = runBlocking {
        val file = Files.createTempDirectory("tokens").resolve("tokens.enc")
        val store = TokenStore(file, key)
        store.putUser(tokens)
        val sessionId = store.newSession(42)

        val bytes = Files.readAllBytes(file).decodeToString(throwOnInvalidSequence = false)
        assertFalse("ghu_secret" in bytes || sessionId in bytes)

        val reopened = TokenStore(file, key)
        assertEquals(tokens, reopened.user(42))
        assertEquals(42, reopened.session(sessionId)?.userId)
    }

    @Test fun `deleting a user drops their sessions`() = runBlocking {
        val file = Files.createTempDirectory("tokens").resolve("tokens.enc")
        val store = TokenStore(file, key)
        store.putUser(tokens)
        val sessionId = store.newSession(42)
        store.deleteUser(42)
        assertNull(store.user(42))
        assertNull(store.session(sessionId))
        assertNull(TokenStore(file, key).session(sessionId))
    }

    @Test fun `wrong key can't read the file`() {
        val file = Files.createTempDirectory("tokens").resolve("tokens.enc")
        runBlocking { TokenStore(file, key).putUser(tokens) }
        assertFailsWith<Exception> { TokenStore(file, ByteArray(32)) }
    }
}

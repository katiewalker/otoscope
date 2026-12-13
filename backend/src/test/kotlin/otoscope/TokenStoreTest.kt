package otoscope

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class TokenStoreTest {
    @Test fun `Encrypt the tokens on disk, and read them back after a restart`() = runBlocking<Unit> {
        val store = TokenStore(file, key)
        store.putUser(rin)

        val bytes = Files.readAllBytes(file).decodeToString(throwOnInvalidSequence = false)
        assertFalse(rin.accessToken in bytes)
        assertEquals(rin, TokenStore(file, key).user(rin.userId))
    }

    @Test fun `Save the deletion when a user's tokens are deleted`() = runBlocking<Unit> {
        val store = TokenStore(file, key)
        store.putUser(rin)
        store.deleteUser(rin.userId)
        assertNull(store.user(rin.userId))
        assertNull(TokenStore(file, key).user(rin.userId))
    }

    @Test fun `Refuse to open the file with a different key`() {
        runBlocking { TokenStore(file, key).putUser(rin) }
        assertFailsWith<Exception> { TokenStore(file, ByteArray(32) { 9 }) }
    }

    private val file = Files.createTempDirectory("tokens").resolve("tokens.enc")
    private val key = ByteArray(32) { it.toByte() }
    private val rin = UserTokens(
        userId = 42,
        login = "rin-reviewer",
        accessToken = "ghu_rin_secret",
        accessExpiresAt = 1000,
        refreshToken = "ghr_rin_secret",
        refreshExpiresAt = 2000,
        signInId = "rin-sign-in",
    )
}

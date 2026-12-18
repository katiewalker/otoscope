package otoscope

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

class TokenStoreTest {
    @Test
    fun `Encrypt the tokens on disk, and read them back after a restart`() =
        runBlocking<Unit> {
            val rin = tokens(userId = 42, accessToken = "ghu_rin_secret")

            TokenStore(file, key).putUser(rin)

            val bytes = Files.readAllBytes(file).decodeToString(throwOnInvalidSequence = false)
            assertFalse("ghu_rin_secret" in bytes)
            assertEquals(rin, TokenStore(file, key).user(42))
        }

    @Test
    fun `Save the deletion when a user's tokens are deleted`() =
        runBlocking<Unit> {
            val store = TokenStore(file, key)
            store.putUser(tokens(userId = 42))

            store.deleteUser(42)

            assertNull(store.user(42))
            assertNull(TokenStore(file, key).user(42))
        }

    @Test
    fun `Refuse to open the file with a different key`() {
        val differentKey = ByteArray(32) { 9 }
        runBlocking { TokenStore(file, key).putUser(tokens(userId = 42)) }

        val error = runCatching { TokenStore(file, differentKey) }.exceptionOrNull()

        assertIs<Exception>(error)
    }

    private val file = Files.createTempDirectory("tokens").resolve("tokens.enc")
    private val key = ByteArray(32) { it.toByte() }

    private fun tokens(userId: Long, accessToken: String = "ghu_secret") =
        UserTokens(
            userId = userId,
            login = "rin-reviewer",
            accessToken = accessToken,
            accessExpiresAt = 1000,
            refreshToken = "ghr_secret",
            refreshExpiresAt = 2000,
        )
}

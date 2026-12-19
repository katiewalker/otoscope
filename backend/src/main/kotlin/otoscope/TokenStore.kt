package otoscope

import com.google.crypto.tink.Aead
import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.aead.AesGcmKey
import com.google.crypto.tink.aead.AesGcmParameters
import com.google.crypto.tink.subtle.AesGcmJce
import com.google.crypto.tink.util.SecretBytes
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class UserTokens(
    val userId: Long,
    val login: String,
    val accessToken: String,
    /** Epoch seconds. */
    val accessExpiresAt: Long,
    val refreshToken: String,
    val refreshExpiresAt: Long,
)

@Serializable private data class StoreData(val users: Map<Long, UserTokens> = emptyMap())

/**
 * Users' GitHub tokens, kept in one file on the volume, encrypted with Tink's AES-256-GCM, so they
 * survive restarts. Safe to call from any coroutine.
 *
 * ```
 * val store = TokenStore(dataDir.resolve("tokens.enc"), key)
 * store.putUser(tokens)
 * store.user(tokens.userId)?.accessToken
 * ```
 */
class TokenStore(private val file: Path, key: ByteArray) {
    private val aead = aesGcm(key)
    private val mutex = Mutex()
    private var data: StoreData = load()

    suspend fun user(userId: Long): UserTokens? = mutex.withLock { data.users[userId] }

    suspend fun users(): List<UserTokens> = mutex.withLock { data.users.values.toList() }

    suspend fun putUser(tokens: UserTokens) = update {
        it.copy(users = it.users + (tokens.userId to tokens))
    }

    suspend fun deleteUser(userId: Long) = update { it.copy(users = it.users - userId) }

    private suspend fun update(change: (StoreData) -> StoreData) = mutex.withLock {
        data = change(data)
        save(data)
    }

    private fun load(): StoreData {
        if (!Files.exists(file)) return StoreData()
        val plain = aead.decrypt(Files.readAllBytes(file), AAD)
        return json.decodeFromString(plain.decodeToString())
    }

    private fun save(d: StoreData) {
        val sealed = aead.encrypt(json.encodeToString(d).encodeToByteArray(), AAD)
        Files.createDirectories(file.parent)
        val tmp = file.resolveSibling(file.fileName.toString() + ".tmp")
        Files.write(tmp, sealed)
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private companion object {
        const val KEY_SIZE_BYTES = 32
        const val IV_SIZE_BYTES = 12
        const val TAG_SIZE_BYTES = 16
        val AAD = "otoscope-tokens-v1".encodeToByteArray()
        val json = Json { ignoreUnknownKeys = true }

        // NO_PREFIX keeps the file as plain IV + ciphertext + tag, with no Tink key ID in front.
        fun aesGcm(key: ByteArray): Aead =
            AesGcmJce.create(
                AesGcmKey.builder()
                    .setParameters(
                        AesGcmParameters.builder()
                            .setKeySizeBytes(KEY_SIZE_BYTES)
                            .setIvSizeBytes(IV_SIZE_BYTES)
                            .setTagSizeBytes(TAG_SIZE_BYTES)
                            .setVariant(AesGcmParameters.Variant.NO_PREFIX)
                            .build(),
                    )
                    .setKeyBytes(SecretBytes.copyFrom(key, InsecureSecretKeyAccess.get()))
                    .build(),
            )
    }
}

fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

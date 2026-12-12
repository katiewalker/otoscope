package otoscope

import com.google.crypto.tink.Aead
import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.aead.AesGcmKey
import com.google.crypto.tink.aead.AesGcmParameters
import com.google.crypto.tink.subtle.AesGcmJce
import com.google.crypto.tink.util.SecretBytes
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.security.SecureRandom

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

@Serializable
data class StoredSession(val userId: Long)

@Serializable
private data class StoreData(
    val users: Map<Long, UserTokens> = emptyMap(),
    /** Keyed by SHA-256 of the session ID, so the file never holds a usable cookie. */
    val sessions: Map<String, StoredSession> = emptyMap(),
)

/**
 * Users' GitHub tokens and sign-in sessions, kept in one file on the volume, encrypted
 * with Tink's AES-256-GCM, so they survive restarts. Safe to call from any coroutine.
 *
 * ```
 * val store = TokenStore(dataDir.resolve("tokens.enc"), key)
 * store.putUser(tokens)
 * val cookieValue = store.newSession(tokens.userId)
 * store.session(cookieValue)?.userId
 * ```
 */
class TokenStore(private val file: Path, key: ByteArray) {
    private val aead = aesGcm(key)
    private val mutex = Mutex()
    private val random = SecureRandom()
    private var data: StoreData = load()

    suspend fun user(userId: Long): UserTokens? = mutex.withLock { data.users[userId] }

    suspend fun allUsers(): List<UserTokens> = mutex.withLock { data.users.values.toList() }

    suspend fun putUser(tokens: UserTokens) = update { it.copy(users = it.users + (tokens.userId to tokens)) }

    /** Deletes the user's tokens and every session they have. */
    suspend fun deleteUser(userId: Long) = update { d ->
        d.copy(users = d.users - userId, sessions = d.sessions.filterValues { it.userId != userId })
    }

    /** Starts a session and returns its ID, which goes in the cookie. */
    suspend fun newSession(userId: Long): String {
        val bytes = ByteArray(32).also(random::nextBytes)
        val id = bytes.toHex()
        update { it.copy(sessions = it.sessions + (hash(id) to StoredSession(userId))) }
        return id
    }

    suspend fun session(id: String): StoredSession? = mutex.withLock { data.sessions[hash(id)] }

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
        val AAD = "otoscope-tokens-v1".encodeToByteArray()
        val json = Json { ignoreUnknownKeys = true }
        // NO_PREFIX keeps the file as plain IV + ciphertext + tag, with no Tink key ID in front.
        fun aesGcm(key: ByteArray): Aead = AesGcmJce.create(
            AesGcmKey.builder()
                .setParameters(
                    AesGcmParameters.builder()
                        .setKeySizeBytes(32).setIvSizeBytes(12).setTagSizeBytes(16)
                        .setVariant(AesGcmParameters.Variant.NO_PREFIX)
                        .build(),
                )
                .setKeyBytes(SecretBytes.copyFrom(key, InsecureSecretKeyAccess.get()))
                .build(),
        )
        fun hash(id: String) = MessageDigest.getInstance("SHA-256").digest(id.encodeToByteArray()).toHex()
    }
}

fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

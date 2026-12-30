package app.mynotes.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import app.mynotes.data.db.MiscDao
import app.mynotes.data.db.VaultRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** The data key, sealed with the vault password. Safe to put in a backup: useless without the password. */
@Serializable
data class SealedKey(val vaultId: String, val kdf: String = "PBKDF2WithHmacSHA256", val iterations: Int, val salt: String, val sealed: String)

@Serializable
private data class VaultFile(val key: SealedKey, val bioSealed: String? = null)

enum class VaultState { NOT_SET_UP, LOCKED, UNLOCKED }

class VaultLockedException : IllegalStateException("Private notes are locked")

/**
 * Holds the key that encrypts private notes. The key is random, exists in memory only while unlocked, and
 * is stored in two sealed copies: one opened by the vault password and, optionally, one opened by a
 * fingerprint through the Android Keystore.
 */
class Vault(private val dao: MiscDao) {
    private val _state = MutableStateFlow(VaultState.LOCKED)
    val state: StateFlow<VaultState> = _state
    private val _bio = MutableStateFlow(false)
    val biometricEnabled: StateFlow<Boolean> = _bio

    @Volatile private var dataKey: ByteArray? = null
    @Volatile private var file: VaultFile? = null

    suspend fun load() {
        file = dao.vault()?.let { Json.decodeFromString(VaultFile.serializer(), it.json) }
        _bio.value = file?.bioSealed != null
        _state.value = if (file == null) VaultState.NOT_SET_UP else if (dataKey != null) VaultState.UNLOCKED else VaultState.LOCKED
    }

    val sealedKey: SealedKey? get() = file?.key
    val isUnlocked get() = dataKey != null

    private suspend fun store(f: VaultFile) {
        dao.putVault(VaultRow(json = Json.encodeToString(VaultFile.serializer(), f)))
        file = f
        _bio.value = f.bioSealed != null
    }

    suspend fun create(password: String) = withContext(Dispatchers.Default) {
        check(file == null) { "Vault already exists" }
        val key = randomBytes(32)
        store(VaultFile(seal(UUID.randomUUID().toString(), key, password)))
        dataKey = key
        _state.value = VaultState.UNLOCKED
    }

    /** Takes over the vault of a backup on a phone that has none yet. */
    suspend fun adopt(sealed: SealedKey) {
        check(file == null) { "Vault already exists" }
        store(VaultFile(sealed))
        _state.value = VaultState.LOCKED
    }

    /** The same key under a new password that was set on another phone. */
    suspend fun replaceSealedKey(sealed: SealedKey) { val f = checkNotNull(file); check(f.key.vaultId == sealed.vaultId); store(f.copy(key = sealed)) }

    suspend fun unlock(password: String): Boolean = withContext(Dispatchers.Default) {
        val f = file ?: return@withContext false
        val key = open(f.key, password) ?: return@withContext false
        dataKey = key
        _state.value = VaultState.UNLOCKED
        true
    }

    suspend fun changePassword(new: String) = withContext(Dispatchers.Default) {
        val f = checkNotNull(file)
        store(f.copy(key = seal(f.key.vaultId, key(), new)))
    }

    fun lock() {
        dataKey = null
        if (file != null) _state.value = VaultState.LOCKED
    }

    // --- Fingerprint -----------------------------------------------------------------------------------

    private val keyStore by lazy { KeyStore.getInstance("AndroidKeyStore").apply { load(null) } }

    /** A cipher to show in the fingerprint prompt when turning fingerprint unlock on. */
    fun cipherToEnableBiometric(): Cipher {
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(BIO_KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(true)
                .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                // Adding a new finger to the phone makes this key unusable, so the password is asked for again.
                .setInvalidatedByBiometricEnrollment(true)
                .build()
        )
        return Cipher.getInstance(GCM).apply { init(Cipher.ENCRYPT_MODE, gen.generateKey()) }
    }

    suspend fun enableBiometric(authenticated: Cipher) {
        val sealed = authenticated.iv + authenticated.doFinal(key())
        store(checkNotNull(file).copy(bioSealed = b64(sealed)))
    }

    suspend fun disableBiometric() {
        runCatching { keyStore.deleteEntry(BIO_KEY) }
        file?.let { store(it.copy(bioSealed = null)) }
    }

    /** Null when the fingerprint key no longer exists; the password still works in that case. */
    suspend fun cipherToUnlock(): Cipher? {
        val blob = file?.bioSealed ?: return null
        return try {
            val key = keyStore.getKey(BIO_KEY, null) as? SecretKey ?: throw KeyPermanentlyInvalidatedException()
            Cipher.getInstance(GCM).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, unb64(blob), 0, 12)) }
        } catch (e: GeneralSecurityException) {
            disableBiometric()
            null
        }
    }

    fun unlock(authenticated: Cipher): Boolean {
        val blob = unb64(file?.bioSealed ?: return false)
        dataKey = try { authenticated.doFinal(blob, 12, blob.size - 12) } catch (e: GeneralSecurityException) { return false }
        _state.value = VaultState.UNLOCKED
        return true
    }

    // --- Using the key ---------------------------------------------------------------------------------

    private fun key(): ByteArray = dataKey ?: throw VaultLockedException()

    fun encrypt(plain: ByteArray): ByteArray = encrypt(key(), plain)
    fun decrypt(data: ByteArray): ByteArray = decrypt(key(), data)
    fun encrypting(out: OutputStream): OutputStream = ChunkedCipher.encrypting(key(), out)
    fun decrypting(input: InputStream): InputStream = ChunkedCipher.decrypting(key(), input)

    companion object {
        const val MIN_PASSWORD = 6
        private const val ITERATIONS = 600_000
        private const val BIO_KEY = "mynotes_vault_fingerprint"
        private const val GCM = "AES/GCM/NoPadding"

        fun randomBytes(n: Int) = ByteArray(n).also { SecureRandom().nextBytes(it) }
        fun b64(b: ByteArray): String = Base64.getEncoder().encodeToString(b)
        fun unb64(s: String): ByteArray = Base64.getDecoder().decode(s)

        fun derive(password: String, salt: ByteArray, iterations: Int): ByteArray {
            val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
            return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded } finally { spec.clearPassword() }
        }

        fun encrypt(key: ByteArray, plain: ByteArray): ByteArray {
            val c = Cipher.getInstance(GCM).apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }
            return c.iv + c.doFinal(plain)
        }

        fun decrypt(key: ByteArray, data: ByteArray): ByteArray = try {
            if (data.size < 28) throw DamagedDataException()
            Cipher.getInstance(GCM).run { init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, data, 0, 12)); doFinal(data, 12, data.size - 12) }
        } catch (e: GeneralSecurityException) { throw DamagedDataException(e) }

        fun seal(vaultId: String, key: ByteArray, password: String): SealedKey {
            val salt = randomBytes(16)
            return SealedKey(vaultId, iterations = ITERATIONS, salt = b64(salt), sealed = b64(encrypt(derive(password, salt, ITERATIONS), key)))
        }

        /** Null when the password is wrong. */
        fun open(s: SealedKey, password: String): ByteArray? = try {
            require(s.kdf == "PBKDF2WithHmacSHA256" && s.iterations in 1..5_000_000)
            decrypt(derive(password, unb64(s.salt), s.iterations), unb64(s.sealed))
        } catch (e: DamagedDataException) { null }
    }
}

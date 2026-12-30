package app.mynotes.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Protects small secrets that the app must be able to read without the user, such as the relay key. */
interface SecretBox {
    fun seal(s: String): String
    /** Null if the secret can no longer be read, for example after restoring the phone. */
    fun open(s: String): String?
}

class KeystoreBox : SecretBox {
    private val ks by lazy { KeyStore.getInstance("AndroidKeyStore").apply { load(null) } }

    private fun key(): SecretKey = ks.getKey(ALIAS, null) as? SecretKey ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
        init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        generateKey()
    }

    override fun seal(s: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Vault.b64(c.iv + c.doFinal(s.encodeToByteArray()))
    }

    override fun open(s: String): String? = try {
        val b = Vault.unb64(s)
        Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12)); doFinal(b, 12, b.size - 12) }.decodeToString()
    } catch (e: GeneralSecurityException) { null } catch (e: IllegalArgumentException) { null }

    private companion object { const val ALIAS = "mynotes_secrets" }
}

package com.imheng.screencoach

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** User choices. API keys are encrypted with a key that never leaves the phone's Keystore. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var mode: CoachMode
        get() = CoachMode.entries.firstOrNull { it.name == prefs.getString("mode", null) } ?: CoachMode.GAME
        set(v) = prefs.edit().putString("mode", v.name).apply()

    var goal: String
        get() = prefs.getString("goal", "").orEmpty()
        set(v) = prefs.edit().putString("goal", v).apply()

    var language: AnswerLanguage
        get() = AnswerLanguage.entries.firstOrNull { it.name == prefs.getString("language", null) } ?: AnswerLanguage.KHMER
        set(v) = prefs.edit().putString("language", v.name).apply()

    /** Seconds between automatic looks; 0 means only when tapped. */
    var intervalSeconds: Int
        get() = prefs.getInt("interval", 0)
        set(v) = prefs.edit().putInt("interval", v).apply()

    var model: CoachModel
        get() = CoachModel.entries.firstOrNull { it.name == prefs.getString("model", null) } ?: CoachModel.GEMINI_SMART
        set(v) = prefs.edit().putString("model", v.name).apply()

    var speak: Boolean
        get() = prefs.getBoolean("speak", false)
        set(v) = prefs.edit().putBoolean("speak", v).apply()

    fun apiKey(provider: Provider): String? = prefs.getString("key_$provider", null)?.let { stored ->
        // If the Keystore entry was lost (e.g. phone reset), treat it as "no key saved".
        runCatching { decrypt(stored) }.getOrNull()
    }

    fun saveApiKey(provider: Provider, key: String) =
        prefs.edit().putString("key_$provider", encrypt(key)).apply()

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(
            ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }.generateKey()
    }

    private fun encrypt(text: String): String {
        val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, secretKey()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String {
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORM).apply {
            init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, bytes, 0, IV_SIZE))
        }
        return String(cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE))
    }

    companion object {
        /** Which AI a pasted key belongs to, or null if it cannot be a key. */
        fun providerOf(key: String): Provider? = when {
            key.length < 20 || key.any { it.code !in 33..126 } -> null
            key.startsWith("sk-ant-") -> Provider.CLAUDE
            key.startsWith("AIza") || key.startsWith("AQ.") -> Provider.GEMINI
            else -> null
        }

        private const val ALIAS = "api_key"
        private const val TRANSFORM = "AES/GCM/NoPadding"
        private const val IV_SIZE = 12
    }
}

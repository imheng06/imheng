package app.mynotes.security

import android.app.Activity
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.crypto.Cipher
import kotlin.coroutines.resume

/** The system fingerprint dialog as suspending functions. */
object Fingerprint {
    fun available(a: Activity) = a.getSystemService(BiometricManager::class.java)?.canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
    fun lockAvailable(a: Activity) = a.getSystemService(BiometricManager::class.java)?.canAuthenticate(BIOMETRIC_STRONG or DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS

    /** Fingerprint, or the phone's own PIN or pattern. Used for the app lock. */
    suspend fun confirm(a: Activity, title: String): Boolean =
        show(a, BiometricPrompt.Builder(a).setTitle(title).setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL).build(), null) != null

    /** Fingerprint only: it releases a key inside the phone's secure hardware. Null when cancelled. */
    suspend fun use(a: Activity, title: String, negative: String, cipher: Cipher): Cipher? = show(
        a, BiometricPrompt.Builder(a).setTitle(title).setAllowedAuthenticators(BIOMETRIC_STRONG).setConfirmationRequired(false)
            .setNegativeButton(negative, a.mainExecutor) { _, _ -> pending?.invoke() }.build(), cipher,
    )?.cryptoObject?.cipher

    private var pending: (() -> Unit)? = null

    private suspend fun show(a: Activity, p: BiometricPrompt, cipher: Cipher?): BiometricPrompt.AuthenticationResult? = suspendCancellableCoroutine { c ->
        val cancel = CancellationSignal()
        fun finish(r: BiometricPrompt.AuthenticationResult?) { pending = null; if (c.isActive) c.resume(r) }
        pending = { finish(null) }
        c.invokeOnCancellation { cancel.cancel() }
        val cb = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = finish(result)
            override fun onAuthenticationError(code: Int, message: CharSequence?) = finish(null)
        }
        if (cipher == null) p.authenticate(cancel, a.mainExecutor, cb) else p.authenticate(BiometricPrompt.CryptoObject(cipher), cancel, a.mainExecutor, cb)
    }
}

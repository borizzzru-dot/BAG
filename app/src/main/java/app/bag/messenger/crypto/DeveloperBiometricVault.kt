package app.bag.messenger.crypto

import app.bag.messenger.i18n.tr

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.annotation.RequiresApi
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Stores only an AES-GCM encrypted owner password and an opaque binding.
 * A platform-authenticated CryptoObject is mandatory for every encryption and
 * decryption. The caller still asks BAG's server to authenticate every unlock.
 */
internal class DeveloperBiometricVault(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("developer_biometric_v1", Context.MODE_PRIVATE)
    companion object {
        private const val PREFIX = "bag.developer.biometric."
        private val lock = Any()
    }

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun alias(binding: String) = PREFIX + binding
    private fun valid(binding: String?) = binding?.matches(Regex("[a-f0-9]{64}")) == true

    fun clear() = synchronized(lock) {
        val old = prefs.getString("binding", null)
        // Remove ciphertext first; a failed key deletion cannot restore the secret.
        prefs.edit().clear().commit()
        if (valid(old)) runCatching { keyStore().deleteEntry(alias(old!!)) }
        // Remove an orphaned key after an interrupted enrollment as well.
        runCatching {
            val ks = keyStore()
            java.util.Collections.list(ks.aliases()).filter { it.startsWith(PREFIX) }.forEach { ks.deleteEntry(it) }
        }
        Unit
    }

    fun reconcile(binding: String?) = synchronized(lock) {
        val old = prefs.getString("binding", null)
        if (old != null && (!valid(binding) || old != binding)) clear()
    }

    fun ready(binding: String?): Boolean = synchronized(lock) {
        reconcile(binding)
        if (Build.VERSION.SDK_INT < 30 || !valid(binding)) return@synchronized false
        val stored = prefs.getString("binding", null) == binding
        if (!stored) return@synchronized false
        val status = availability()
        if (status == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ||
            status == BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE) {
            clear()
            return@synchronized false
        }
        try {
            keyStore().containsAlias(alias(binding!!)) &&
                prefs.contains("iv") && prefs.contains("ciphertext")
        } catch (_: Exception) {
            clear()
            false
        }
    }

    fun available(): Boolean = Build.VERSION.SDK_INT >= 30 &&
        availability() == BiometricManager.BIOMETRIC_SUCCESS

    @RequiresApi(30)
    private fun availability(): Int = try {
        appContext.getSystemService(BiometricManager::class.java)
            ?.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            ?: BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE
    } catch (_: Exception) {
        BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE
    }

    /** Called only after server password authentication and explicit opt-in. */
    suspend fun enroll(context: Context, binding: String, password: ByteArray): Boolean {
        if (Build.VERSION.SDK_INT < 30 || !valid(binding) || !available() || password.isEmpty() || password.size > 512) return false
        try {
            val cipher = synchronized(lock) {
                clear()
                val key = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                    init(KeyGenParameterSpec.Builder(alias(binding), KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .setUserAuthenticationRequired(true)
                        .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                        .setInvalidatedByBiometricEnrollment(true)
                        .setRandomizedEncryptionRequired(true)
                        .build())
                }.generateKey()
                Cipher.getInstance("AES/GCM/NoPadding").apply {
                    init(Cipher.ENCRYPT_MODE, key)
                }
            }
            val authorized = withTimeoutOrNull(45_000) { prompt(context, cipher, tr("Подключить биометрию")) } ?: return false
            authorized.updateAAD(binding.toByteArray(Charsets.US_ASCII))
            val encrypted = authorized.doFinal(password)
            val iv = authorized.iv
            return synchronized(lock) {
                // If the account was revoked during the prompt, its key has
                // been removed and enrollment must not recreate it.
                if (!keyStore().containsAlias(alias(binding))) false
                else prefs.edit().putString("binding", binding)
                    .putString("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
                    .putString("ciphertext", Base64.encodeToString(encrypted, Base64.NO_WRAP))
                    .commit()
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { return false }
        finally {
            if (prefs.getString("binding", null) != binding) {
                synchronized(lock) { runCatching { keyStore().deleteEntry(alias(binding)) } }
            }
        }
    }

    suspend fun unlock(context: Context, binding: String): ByteArray? {
        if (Build.VERSION.SDK_INT < 30 || !ready(binding) || !available()) return null
        val prepared = try {
            synchronized(lock) {
                val iv = Base64.decode(prefs.getString("iv", "") ?: "", Base64.NO_WRAP)
                val ciphertext = Base64.decode(prefs.getString("ciphertext", "") ?: "", Base64.NO_WRAP)
                require(iv.size == 12 && ciphertext.size in 17..528)
                val key = keyStore().getKey(alias(binding), null) as SecretKey
                Cipher.getInstance("AES/GCM/NoPadding").apply {
                    init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                } to ciphertext
            }
        } catch (_: Exception) { clear(); return null }
        return try {
            val authorized = withTimeoutOrNull(45_000) { prompt(context, prepared.first, tr("Вход в раздел разработчика")) } ?: return null
            synchronized(lock) {
                if (prefs.getString("binding", null) != binding || !keyStore().containsAlias(alias(binding))) null
                else {
                    authorized.updateAAD(binding.toByteArray(Charsets.US_ASCII))
                    authorized.doFinal(prepared.second)
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { clear(); null }
    }

    @RequiresApi(30)
    private suspend fun prompt(context: Context, cipher: Cipher, title: String): Cipher? =
        suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            try {
                val prompt = BiometricPrompt.Builder(context)
                    .setTitle(title)
                    .setSubtitle(tr("Подтвердите биометрию на этом устройстве"))
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                    .setNegativeButton(tr("Отмена"), context.mainExecutor) { _, _ ->
                        if (continuation.isActive) continuation.resume(null)
                    }.build()
                prompt.authenticate(BiometricPrompt.CryptoObject(cipher), signal, context.mainExecutor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            if (continuation.isActive) continuation.resume(result.cryptoObject?.cipher)
                        }
                        override fun onAuthenticationError(code: Int, message: CharSequence) {
                            if (continuation.isActive) continuation.resume(null)
                        }
                    })
            } catch (_: Exception) {
                if (continuation.isActive) continuation.resume(null)
            }
        }
}

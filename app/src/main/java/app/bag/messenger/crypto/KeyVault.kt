package app.bag.messenger.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Хранит секретный ключ аккаунта в файле, зашифрованном ключом Android Keystore
 * (сам ключ-обёртка из устройства не извлекается). Если Keystore недоступен — запасной вариант
 * без обёртки, чтобы приложение продолжало работать.
 */
class KeyVault(ctx: Context) {
    private val file = File(ctx.filesDir, "bag_account_key.bin")

    private fun wrapKey(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build()
            )
            generateKey()
        }
    }.getOrNull()

    fun exists() = file.exists()

    fun save(privB64: String) {
        val k = wrapKey()
        val out = if (k == null) "P:$privB64".toByteArray() else {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, k)
            "W:".toByteArray() + c.iv + c.doFinal(privB64.toByteArray())
        }
        file.writeBytes(out)
    }

    fun load(): String? = runCatching {
        val raw = file.readBytes()
        when (raw.take(2).toByteArray().toString(Charsets.US_ASCII)) {
            "P:" -> String(raw, 2, raw.size - 2)
            "W:" -> {
                val k = wrapKey() ?: return null
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, raw.copyOfRange(2, 14)))
                String(c.doFinal(raw, 14, raw.size - 14))
            }
            else -> null
        }
    }.getOrNull()

    fun clear() {
        runCatching { file.delete() }
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) }
    }

    private companion object { const val ALIAS = "bag_account_wrap" }
}

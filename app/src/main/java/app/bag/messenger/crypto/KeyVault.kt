package app.bag.messenger.crypto

import app.bag.messenger.i18n.tr

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Account and local state encryption. Keystore failure is surfaced, never written in plaintext. */
class KeyVault(ctx: Context) {
    private val file = AtomicFile(File(ctx.filesDir, "bag_account_key.bin"))
    private fun wrapKey(alias: String, create: Boolean): SecretKey = synchronized(keyLock) {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey) ?: run {
            check(create) { tr("Ключ хранилища недоступен") }
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build())
                generateKey()
            }
        }
    }
    fun exists() = file.baseFile.exists()

    fun save(privB64: String) {
        require(Crypto.isValidPrivateKey(privB64))
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, wrapKey(ALIAS, true))
        val out = "W:".toByteArray() + c.iv + c.doFinal(privB64.toByteArray())
        atomicWrite(file, out)
    }

    fun load(): String? = runCatching {
        val raw = file.readFully()
        when (raw.take(2).toByteArray().toString(Charsets.US_ASCII)) {
            "P:" -> String(raw, 2, raw.size - 2).also { save(it) } // migrate only after encryption succeeds
            "W:" -> {
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE, wrapKey(ALIAS, false), GCMParameterSpec(128, raw.copyOfRange(2, 14)))
                String(c.doFinal(raw, 14, raw.size - 14))
            }
            else -> null
        }?.takeIf { Crypto.isValidPrivateKey(it) }
    }.getOrNull()

    fun encryptLocal(bytes: ByteArray, purpose: String): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, wrapKey(STATE_ALIAS, true))
        c.updateAAD(("bag-local-v1:" + purpose).toByteArray())
        return MAGIC + c.iv + c.doFinal(bytes)
    }
    fun decryptLocal(bytes: ByteArray, purpose: String): ByteArray {
        require(bytes.size >= MAGIC.size + 12 + 16 && isEncrypted(bytes))
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, wrapKey(STATE_ALIAS, false), GCMParameterSpec(128, bytes.copyOfRange(MAGIC.size, MAGIC.size + 12)))
        c.updateAAD(("bag-local-v1:" + purpose).toByteArray())
        return c.doFinal(bytes, MAGIC.size + 12, bytes.size - MAGIC.size - 12)
    }
    fun isEncrypted(bytes: ByteArray) = bytes.size >= MAGIC.size && bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)

    fun clear() {
        file.delete()
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) }
    }

    companion object {
        private const val ALIAS = "bag_account_wrap"
        private const val STATE_ALIAS = "bag_state_wrap_v1"
        private val MAGIC = "BAGENC1:".toByteArray()
        private val keyLock = Any()
        fun atomicWrite(file: AtomicFile, bytes: ByteArray) {
            val out = file.startWrite()
            try { out.write(bytes); file.finishWrite(out) }
            catch (e: Exception) { file.failWrite(out); throw e }
        }
    }
}

package app.bag.messenger.ui.chat

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Per-device configuration, never part of BAG account state or a public APK.
 * The API credential cannot be logged or printed by a data-class toString. */
internal class KlipyKeyStore(ctx: Context) {
    private val prefs = ctx.applicationContext.getSharedPreferences("bag_klipy_device",Context.MODE_PRIVATE)
    private val alias = "bag_klipy_api_key_v1"
    private fun key(create:Boolean):SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(alias,null) as? SecretKey
        if(existing!=null)return existing
        require(create)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }
    fun read():String? = runCatching {
        val raw = Base64.getDecoder().decode(prefs.getString("api",null) ?: return null)
        require(raw.size in 29..260)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE,key(false),GCMParameterSpec(128,raw.copyOfRange(0,12)))
        }
        cipher.doFinal(raw,12,raw.size-12).toString(Charsets.UTF_8).takeIf(KlipyProtocol::key)
    }.getOrNull()
    @Synchronized fun save(value:String):Boolean = runCatching {
        require(KlipyProtocol.key(value))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE,key(true)) }
        require(cipher.iv.size==12)
        val encrypted = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        prefs.edit().putString("api",Base64.getEncoder().encodeToString(encrypted)).commit()
    }.getOrDefault(false)
    /** A random stable ID for one device and provider only. Created on explicit
     * request consent, not at start-up. Never derived from a BAG ID or device
     * hardware identifier. */
    @Synchronized fun customer():String {
        val old = prefs.getString("anonymous",null)
        if(old!=null&&KlipyProtocol.customerId(old))return old
        val fresh = UUID.randomUUID().toString()
        check(prefs.edit().putString("anonymous",fresh).commit())
        return fresh
    }
    @Synchronized fun clear():Boolean = runCatching {
        val cleared = prefs.edit().clear().commit()
        if(cleared) KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
        cleared
    }.getOrDefault(false)
}

package app.bag.messenger.crypto

import java.nio.ByteBuffer
import java.security.MessageDigest

/** One device/account/server binding. No account or token is written to the biometric store. */
internal object DeveloperBiometricBinding {
    fun from(id: String, token: String, pub: String, server: String): String? {
        if (id.isBlank() || token.isBlank() || pub.isBlank() || server.isBlank()) return null
        val md = MessageDigest.getInstance("SHA-256")
        listOf("bag-klipy-developer-biometric-v1", id, token, pub, server).forEach { value ->
            val bytes = value.toByteArray(Charsets.UTF_8)
            md.update(ByteBuffer.allocate(4).putInt(bytes.size).array())
            md.update(bytes)
            bytes.fill(0)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

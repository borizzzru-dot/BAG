package app.bag.messenger.crypto

import app.bag.messenger.i18n.tr

import java.security.KeyFactory
import java.security.AlgorithmParameters
import java.security.interfaces.ECPublicKey
import java.security.interfaces.ECPrivateKey
import java.security.spec.ECParameterSpec
import java.security.spec.ECFieldFp
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Сквозное шифрование BAG.
 *  - ключ аккаунта: EC P-256; открытая часть (X.509, base64) хранится на сервере и в контактах;
 *  - общий ключ пары = HKDF-SHA256(ECDH(мой секретный, чужой открытый));
 *  - сообщение: AES-256-GCM, случайный nonce, AAD связывает тип, отправителя, получателя и id.
 * Ключ долговременный (нет прямой секретности) — это честно указано в настройках приложения.
 */
object Crypto {
    private val rnd = SecureRandom()
    private val b64e = Base64.getEncoder()
    private val b64d = Base64.getDecoder()

    class KeyPairB64(val pub: String, val priv: String)

    fun generateKeyPair(): KeyPairB64 {
        val g = KeyPairGenerator.getInstance("EC")
        g.initialize(ECGenParameterSpec("secp256r1"), rnd)
        val kp = g.generateKeyPair()
        return KeyPairB64(b64e.encodeToString(kp.public.encoded), b64e.encodeToString(kp.private.encoded))
    }

    private val p256: ECParameterSpec by lazy {
        AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }
            .getParameterSpec(ECParameterSpec::class.java)
    }
    private fun isP256(params: ECParameterSpec): Boolean =
        params.curve == p256.curve && params.generator == p256.generator &&
            params.order == p256.order && params.cofactor == p256.cofactor

    fun isValidPublicKey(encoded: String): Boolean = runCatching {
        require(encoded.length <= 512)
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(b64d.decode(encoded))) as ECPublicKey
        val point = key.w
        val modulus = (p256.curve.field as ECFieldFp).p
        isP256(key.params) && point.affineX.signum() >= 0 && point.affineX < modulus &&
            point.affineY.signum() >= 0 && point.affineY < modulus &&
            point.affineY.pow(2).mod(modulus) ==
                (point.affineX.pow(3) + p256.curve.a * point.affineX + p256.curve.b).mod(modulus)
    }.getOrDefault(false)
    fun isValidPrivateKey(encoded: String): Boolean = runCatching {
        require(encoded.length <= 1024)
        val key = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(b64d.decode(encoded))) as ECPrivateKey
        isP256(key.params) && key.s.signum() > 0 && key.s < p256.order
    }.getOrDefault(false)

    /** Общий ключ двух аккаунтов (одинаков с обеих сторон). */
    fun sharedKey(myPrivB64: String, peerPubB64: String): ByteArray {
        require(isValidPrivateKey(myPrivB64) && isValidPublicKey(peerPubB64)) { tr("Некорректный ключ P-256") }
        val kf = KeyFactory.getInstance("EC")
        val priv = kf.generatePrivate(PKCS8EncodedKeySpec(b64d.decode(myPrivB64)))
        val pub = kf.generatePublic(X509EncodedKeySpec(b64d.decode(peerPubB64)))
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(priv)
        ka.doPhase(pub, true)
        return hkdf(ka.generateSecret(), "bag-e2e-v1".toByteArray(), "bag-pair-key".toByteArray(), 32)
    }

    fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(key, "HmacSHA256"))
        return m.doFinal(data)
    }

    fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, len: Int): ByteArray {
        val prk = hmac(if (salt.isEmpty()) ByteArray(32) else salt, ikm)
        var t = ByteArray(0)
        val out = java.io.ByteArrayOutputStream()
        var i = 1
        while (out.size() < len) {
            t = hmac(prk, t + info + byteArrayOf(i.toByte()))
            out.write(t)
            i++
        }
        return out.toByteArray().copyOf(len)
    }

    /** nonce(12) || шифртекст+тег → base64. */
    fun seal(key: ByteArray, aad: String, plain: ByteArray): String {
        val nonce = ByteArray(12).also { rnd.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        c.updateAAD(aad.toByteArray())
        return b64e.encodeToString(nonce + c.doFinal(plain))
    }

    /** null — если данные повреждены, подделаны или ключ не тот. */
    fun open(key: ByteArray, aad: String, sealedB64: String): ByteArray? = try {
        val raw = b64d.decode(sealedB64)
        if (raw.size < 12 + 16) null else {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
            c.updateAAD(aad.toByteArray())
            c.doFinal(raw, 12, raw.size - 12)
        }
    } catch (e: Exception) { null }

    fun sealText(key: ByteArray, aad: String, text: String) = seal(key, aad, text.toByteArray(Charsets.UTF_8))
    fun openText(key: ByteArray, aad: String, sealed: String): String? = open(key, aad, sealed)?.toString(Charsets.UTF_8)

    // ---------------- код привязки устройства ----------------
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    /** 20 символов base32 = 100 бит случайности, в виде XXXX-XXXX-XXXX-XXXX-XXXX. */
    fun newLinkCode(): String {
        val raw = (0 until 20).map { ALPHABET[rnd.nextInt(32)] }.joinToString("")
        return raw.chunked(4).joinToString("-")
    }

    fun normalizeCode(input: String): String =
        input.uppercase().filter { it in ALPHABET }

    fun isValidCode(input: String) = normalizeCode(input).length == 20

    class LinkKeys(val lid: String, val key: ByteArray)

    fun linkKeys(code: String): LinkKeys {
        val c = normalizeCode(code).toByteArray()
        val lid = MessageDigest.getInstance("SHA-256").digest("bag-link-id".toByteArray() + c)
        val key = hkdf(c, "bag-link-v1".toByteArray(), "bag-link-key".toByteArray(), 32)
        return LinkKeys(lid.joinToString("") { "%02x".format(it) }, key)
    }

    // ---------------- отпечаток ----------------
    /** Номер безопасности пары: 5 групп по 5 цифр, одинаков у обоих собеседников. */
    fun safetyNumber(pubA: String, pubB: String): String {
        val (x, y) = listOf(pubA, pubB).sorted()
        val h = MessageDigest.getInstance("SHA-256").digest("bag-safety".toByteArray() + b64d.decode(x) + b64d.decode(y))
        return (0 until 5).joinToString(" ") { i ->
            val n = ((h[i * 3].toLong() and 0xff) shl 16 or ((h[i * 3 + 1].toLong() and 0xff) shl 8) or (h[i * 3 + 2].toLong() and 0xff)) % 100000
            "%05d".format(n)
        }
    }

    fun toB64(b: ByteArray): String = b64e.encodeToString(b)
    fun fromB64(s: String): ByteArray = b64d.decode(s)
}

package app.bag.messenger.call

import org.webrtc.FrameCryptor
import org.webrtc.FrameCryptorAlgorithm
import org.webrtc.FrameCryptorFactory
import org.webrtc.FrameCryptorKeyProvider
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpSender
import java.security.SecureRandom
import java.util.Base64

/**
 * Шифрование кадров звонка между телефонами BAG на Android (поверх обычного SRTP): AES-GCM встроенным в WebRTC
 * модулем FrameCryptor. Ключ (32 байта) уходит собеседнику в поле xk2 сигнала звонка, а сигналы запечатаны E2E.
 *
 * Формат кадра у FrameCryptor другой, чем BAGX у Windows-версии, поэтому в звонке Android — Windows кадры не шифруются:
 * для этого Windows не получает поле xk2 в понятном ему виде и просто его игнорирует.
 */
class FrameCrypt(private val factory: PeerConnectionFactory, key: ByteArray) {
    private val provider: FrameCryptorKeyProvider = FrameCryptorFactory.createFrameCryptorKeyProvider(
        true, SALT.toByteArray(), 16, MAGIC.toByteArray(), -1, 16, false,
    ).also { p ->
        if (!p.setSharedKey(0, key)) { p.dispose(); error("FrameCryptor key setup failed") }
    }
    private val cryptors = HashMap<String, FrameCryptor>()

    /** Хотя бы один кадр от собеседника расшифрован. */
    @Volatile var decrypted = false; private set
    @Volatile var enabled = true; private set
    @Volatile var disposed = false; private set
    /** Модуль (id кадрового шифратора) -> с какого момента у него идут ошибки; нет записи — ошибок нет. */
    private val failingSince = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private val observer = FrameCryptor.Observer { id, state ->
        when (state) {
            FrameCryptor.FrameCryptionState.OK -> { if (id.startsWith("r:")) decrypted = true; failingSince.remove(id) }
            FrameCryptor.FrameCryptionState.DECRYPTIONFAILED,
            FrameCryptor.FrameCryptionState.ENCRYPTIONFAILED,
            FrameCryptor.FrameCryptionState.MISSINGKEY -> failingSince.putIfAbsent(id, System.currentTimeMillis())
            else -> {}
        }
    }

    /** Ошибки идут дольше [ms] миллисекунд подряд: ключ не подошёл или собеседник шлёт кадры без шифрования. */
    fun failingFor(ms: Long): Boolean {
        val now = System.currentTimeMillis()
        return enabled && failingSince.values.any { now - it >= ms }
    }

    fun attachSender(s: RtpSender?): Boolean = s == null || attach("s:" + s.id()) {
        FrameCryptorFactory.createFrameCryptorForRtpSender(factory, s, it, FrameCryptorAlgorithm.AES_GCM, provider)
    }
    fun attachReceiver(r: RtpReceiver?): Boolean = r == null || attach("r:" + r.id()) {
        FrameCryptorFactory.createFrameCryptorForRtpReceiver(factory, r, it, FrameCryptorAlgorithm.AES_GCM, provider)
    }

    @Synchronized
    private fun attach(id: String, create: (String) -> FrameCryptor): Boolean {
        if (disposed) return false
        if (cryptors.containsKey(id)) return true
        var created: FrameCryptor? = null
        return runCatching {
            val c = create(id)
            created = c
            c.setKeyIndex(0)
            c.setObserver(observer)
            c.setEnabled(true)
            check(c.isEnabled && c.keyIndex == 0)
            cryptors[id] = c
            true
        }.getOrElse {
            created?.let { c -> runCatching { c.setObserver(null) }; runCatching { c.dispose() } }
            false
        }
    }

    @Synchronized
    fun dispose() {
        if (disposed) return
        disposed = true
        enabled = false
        cryptors.values.forEach { runCatching { it.setObserver(null) }; runCatching { it.setEnabled(false) }; runCatching { it.dispose() } }
        cryptors.clear()
        runCatching { provider.dispose() }
    }
}

private const val SALT = "LKFrameEncryptionKey"
private const val MAGIC = "LK-ROCKS"

fun newCallKey(): ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }
fun encodeCallKey(k: ByteArray): String = Base64.getEncoder().encodeToString(k)
/** Ключ из сигнала или null, если поле пустое или повреждено. */
fun decodeCallKey(s: String?): ByteArray? = s?.takeIf { it.isNotEmpty() }
    ?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }?.takeIf { it.size == 32 }

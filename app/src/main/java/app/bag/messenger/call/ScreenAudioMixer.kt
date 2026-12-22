package app.bag.messenger.call

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Build
import androidx.annotation.RequiresApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Звук устройства для показа экрана (Android 10+): записываем то, что играют другие приложения
 * (AudioPlaybackCapture через MediaProjection), и подмешиваем в поток микрофона WebRTC.
 * Голос собеседника в запись не попадает (его usage — VOICE_COMMUNICATION), эха нет.
 */
class ScreenAudioMixer {
    /** Микрофон выключен, а звук устройства продолжает идти. */
    @Volatile var micMuted = false
    @Volatile var gain = 0.8f

    private var record: AudioRecord? = null
    private var thread: Thread? = null
    @Volatile private var running = false

    private val lock = Any()
    private val ring = ShortArray(RATE * 2)   // до двух секунд моно
    private var rd = 0
    private var wr = 0
    private var count = 0
    private var tmp = ShortArray(0)

    /** Диагностика: сколько раз вызывался микс и каков наибольший уровень захваченного звука устройства. */
    @Volatile var mixCalls = 0; private set
    @Volatile var peak = 0; private set

    @RequiresApi(Build.VERSION_CODES.Q)
    @SuppressLint("MissingPermission")
    fun start(projection: MediaProjection): Boolean {
        return try {
            val cfg = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            val fmt = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
            val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = AudioRecord.Builder().setAudioFormat(fmt)
                .setBufferSizeInBytes(maxOf(min * 2, RATE / 5 * 2))
                .setAudioPlaybackCaptureConfig(cfg).build()
            if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return false }
            rec.startRecording()
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) { rec.release(); return false }
            record = rec
            running = true
            thread = Thread({
                val chunk = ShortArray(RATE / 100)   // 10 мс
                while (running) {
                    val n = rec.read(chunk, 0, chunk.size)
                    if (n <= 0) { if (n < 0) break else continue }
                    push(chunk, n)
                }
            }, "bag-screen-audio").also { it.isDaemon = true; it.start() }
            true
        } catch (_: Throwable) {
            stop(); false
        }
    }

    fun stop() {
        running = false
        runCatching { record?.stop() }
        runCatching { record?.release() }
        record = null
        thread = null
        synchronized(lock) { rd = 0; wr = 0; count = 0 }
    }

    internal fun push(a: ShortArray, n: Int) = synchronized(lock) {
        for (i in 0 until n) {
            val v = kotlin.math.abs(a[i].toInt()); if (v > peak) peak = v
            ring[wr] = a[i]; wr = (wr + 1) % ring.size
            if (count < ring.size) count++ else rd = (rd + 1) % ring.size
        }
        // задержка не должна копиться: держим не больше ~300 мс
        val keep = RATE * 3 / 10
        if (count > keep) { val drop = count - keep; rd = (rd + drop) % ring.size; count = keep }
    }

    /** Вызывается потоком записи WebRTC (~каждые 10 мс): подмешивает звук устройства в буфер микрофона (PCM 16 бит). */
    fun mix(buf: ByteBuffer, sampleRate: Int, channels: Int) {
        if (channels < 1 || sampleRate < 8000) return
        mixCalls++
        // позиция/предел буфера у WebRTC могут быть не «с нуля»: берём весь буфер целиком
        val sb = buf.duplicate().apply { clear() }.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val total = sb.remaining()
        val frames = total / channels
        if (frames <= 0) return
        val need = (frames.toLong() * RATE / sampleRate).toInt().coerceAtLeast(1)
        if (tmp.size < need) tmp = ShortArray(need)
        var got = 0
        synchronized(lock) {
            got = minOf(need, count)
            for (i in 0 until got) { tmp[i] = ring[rd]; rd = (rd + 1) % ring.size }
            count -= got
        }
        if (got < need) java.util.Arrays.fill(tmp, got, need, 0.toShort())
        val g = gain
        val mute = micMuted
        for (f in 0 until frames) {
            val s = (tmp[(f.toLong() * need / frames).toInt()] * g).toInt()
            for (c in 0 until channels) {
                val i = f * channels + c
                val mic = if (mute) 0 else sb.get(i).toInt()
                sb.put(i, (mic + s).coerceIn(-32768, 32767).toShort())
            }
        }
    }

    private companion object { const val RATE = 48_000 }
}

package app.bag.messenger.call

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenAudioMixerTest {
    private fun buf(vararg v: Int): ByteBuffer {
        val b = ByteBuffer.allocateDirect(v.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        v.forEach { b.putShort(it.toShort()) }
        b.flip(); return b
    }
    private fun read(b: ByteBuffer, n: Int) = (0 until n).map { b.duplicate().order(ByteOrder.LITTLE_ENDIAN).getShort(it * 2).toInt() }

    @Test fun addsDeviceAudioToMic() {
        val m = ScreenAudioMixer().apply { gain = 1f }
        m.push(ShortArray(480) { 100 }, 480)
        val b = buf(*IntArray(480) { 50 })
        m.mix(b, 48000, 1)
        assertEquals(150, read(b, 480)[10])
    }

    @Test fun clampsInsteadOfOverflow() {
        val m = ScreenAudioMixer().apply { gain = 1f }
        m.push(ShortArray(480) { 30000 }, 480)
        val b = buf(*IntArray(480) { 30000 })
        m.mix(b, 48000, 1)
        assertEquals(32767, read(b, 480)[0])
    }

    @Test fun mutedMicKeepsDeviceAudio() {
        val m = ScreenAudioMixer().apply { gain = 1f; micMuted = true }
        m.push(ShortArray(480) { 100 }, 480)
        val b = buf(*IntArray(480) { 5000 })
        m.mix(b, 48000, 1)
        assertEquals(100, read(b, 480)[0])
    }

    @Test fun silenceWhenNothingCaptured() {
        val m = ScreenAudioMixer()
        val b = buf(*IntArray(480) { 70 })
        m.mix(b, 48000, 1)
        assertEquals(70, read(b, 480)[0])
    }

    @Test fun stereoAndLowerRateAreHandled() {
        val m = ScreenAudioMixer().apply { gain = 1f }
        m.push(ShortArray(480) { 10 }, 480)
        val b = buf(*IntArray(320) { 1 })   // 16 кГц, стерео, 10 мс = 160 кадров
        m.mix(b, 16000, 2)
        assertEquals(11, read(b, 320)[5])
    }
}

package app.bag.messenger.ui.chat

import org.junit.Assert.*
import org.junit.Test

class CustomArtTest {
    /** Verify the actual GIF blocks and reconstruct literal indices; no ImageIO/Android runtime. */
    private fun decodedFrames(bytes: ByteArray): List<IntArray> {
        fun u(i: Int): Int = bytes[i].toInt() and 255
        fun le16(i: Int) = u(i) or (u(i + 1) shl 8)
        assertEquals("GIF89a", String(bytes, 0, 6, Charsets.US_ASCII))
        val w = le16(6); val h = le16(8)
        var p = 13 + 3 * (1 shl ((u(10) and 7) + 1))
        val output = mutableListOf<IntArray>()
        fun blocks(): ByteArray {
            val data = java.io.ByteArrayOutputStream()
            while (true) {
                val n = u(p++)
                if (n == 0) return data.toByteArray()
                assertTrue(n <= bytes.size - p)
                data.write(bytes, p, n); p += n
            }
        }
        while (p < bytes.size) {
            when (u(p++)) {
                0x21 -> { p++; blocks() }
                0x2c -> {
                    assertEquals(w, le16(p + 4)); assertEquals(h, le16(p + 6))
                    p += 9
                    assertEquals(8, u(p++))
                    val packed = blocks()
                    val pixels = mutableListOf<Int>()
                    var accumulator = 0
                    var bits = 0
                    var resets = 0
                    var ended = false
                    var codesSinceClear = 0
                    for (byte in packed) {
                        accumulator = accumulator or ((byte.toInt() and 255) shl bits)
                        bits += 8
                        while (bits >= 9 && !ended) {
                            val code = accumulator and 511
                            accumulator = accumulator ushr 9; bits -= 9
                            when (code) {
                                256 -> { resets++; codesSinceClear = 0 }
                                257 -> ended = true
                                else -> {
                                    assertTrue(code in 0..255)
                                    assertTrue(++codesSinceClear <= 200)
                                    pixels += code
                                }
                            }
                        }
                        if (ended) break
                    }
                    assertTrue(ended && resets > 0)
                    assertEquals(w * h, pixels.size)
                    output += pixels.toIntArray()
                }
                0x3b -> {
                    assertEquals(bytes.size, p)
                    return output
                }
                else -> error("Unexpected GIF block")
            }
        }
        error("Missing GIF trailer")
    }

    @Test fun encoderProducesRealGifFramesWithTransparentPixelAndColorPalette() {
        val f1 = intArrayOf(0xffff0000.toInt(), 0xff00ff00.toInt(), 0xff0000ff.toInt(), 0)
        val f2 = intArrayOf(0, 0xff808080.toInt(), 0xffff0000.toInt(), 0xff00ff00.toInt())
        val result = LocalGifEncoder.encode(2, 2, listOf(f1, f2), 35)
        val frames = decodedFrames(result)
        assertEquals(2, frames.size)
        assertArrayEquals(intArrayOf(180, 30, 5, 255), frames.first())
        assertArrayEquals(f2.map { LocalGifEncoder.colorIndex(it) }.toIntArray(), frames[1])
    }

    @Test fun maximumGifFitsBoundAndEveryFrameIsComplete() {
        val side = LocalGifEncoder.SIDE
        val originals = (0 until LocalGifEncoder.MAX_FRAMES).map { f ->
            IntArray(side * side) { i -> 0xff000000.toInt() or ((i * 31 + f * 1201) and 0xffffff) }
        }
        val result = LocalGifEncoder.encode(side, side, originals, 12)
        assertTrue(result.size <= LocalGifEncoder.MAX_BYTES)
        val frames = decodedFrames(result)
        assertEquals(originals.size, frames.size)
        for (i in originals.indices) assertArrayEquals(originals[i].map { LocalGifEncoder.colorIndex(it) }.toIntArray(), frames[i])
    }

    @Test fun invalidGifAndUntrustedCollectionKeysRejected() {
        assertThrows(IllegalArgumentException::class.java) { LocalGifEncoder.encode(2048, 1, listOf(intArrayOf(0), intArrayOf(0)), 12) }
        assertThrows(IllegalArgumentException::class.java) { LocalGifEncoder.encode(1, 1, listOf(intArrayOf(0)), 12) }
        assertThrows(IllegalArgumentException::class.java) { LocalGifEncoder.encode(1, 1, listOf(intArrayOf(0), intArrayOf(0)), 1) }
        val id = "a".repeat(32)
        assertEquals(CustomArtKind.EMOJI, CustomArtKind.fromKey("emoji_$id.png"))
        assertEquals(CustomArtKind.GIF, CustomArtKind.fromKey("gif_$id.gif"))
        assertNull(CustomArtKind.fromKey("../emoji_$id.png"))
        assertNull(CustomArtKind.fromKey("emoji_$id.gif"))
        assertNull(CustomArtKind.fromKey("sticker_cat.png"))
        assertEquals("Мой стикер", CustomMediaStore.cleanLabel("", CustomArtKind.STICKER))
        assertEquals("Пример", CustomMediaStore.cleanLabel("\u202eПример\n", CustomArtKind.STICKER))
    }
}

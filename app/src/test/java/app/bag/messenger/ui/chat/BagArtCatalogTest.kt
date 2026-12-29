package app.bag.messenger.ui.chat

import java.io.File
import java.util.zip.CRC32
import org.junit.Assert.*
import org.junit.Test

class BagArtCatalogTest {
    private val ByteArray.pngSignature get() =
        take(8).map { it.toInt() and 255 } == listOf(137, 80, 78, 71, 13, 10, 26, 10)

    private fun ByteArray.u(at: Int): Int {
        require(at in indices) { "Truncated file at $at" }
        return this[at].toInt() and 255
    }

    private fun ByteArray.le16(at: Int): Int = u(at) or (u(at + 1) shl 8)
    private fun ByteArray.be32(at: Int): Long =
        (u(at).toLong() shl 24) or (u(at + 1).toLong() shl 16) or (u(at + 2).toLong() shl 8) or u(at + 3).toLong()

    private fun validatePng(bytes: ByteArray) {
        require(bytes.pngSignature)
        require(bytes.be32(8) == 13L && String(bytes, 12, 4, Charsets.US_ASCII) == "IHDR")
        require(bytes.be32(16) in 1L..512L && bytes.be32(20) in 1L..512L)
        var p = 8
        var sawData = false
        var ended = false
        while (p < bytes.size) {
            require(p + 12 <= bytes.size) { "Truncated PNG chunk" }
            val size = bytes.be32(p)
            require(size <= bytes.size - p - 12L) { "Truncated PNG chunk data" }
            val n = size.toInt()
            val kind = String(bytes, p + 4, 4, Charsets.US_ASCII)
            val crc = CRC32().apply { update(bytes, p + 4, n + 4) }.value
            require(crc == bytes.be32(p + 8 + n)) { "Invalid $kind CRC" }
            p += n + 12
            when (kind) {
                "IDAT" -> sawData = sawData || n > 0
                "IEND" -> {
                    require(n == 0 && p == bytes.size)
                    ended = true
                    break
                }
            }
        }
        require(sawData && ended) { "Missing PNG image data or trailer" }
    }

    private fun validateGif(bytes: ByteArray) {
        require(bytes.size >= 14)
        require(String(bytes, 0, 6, Charsets.US_ASCII) in listOf("GIF87a", "GIF89a"))
        val width = bytes.le16(6)
        val height = bytes.le16(8)
        require(width in 1..512 && height in 1..512)
        fun colorTableBytes(flags: Int) = if (flags and 0x80 != 0) 3 * (1 shl ((flags and 7) + 1)) else 0
        var p = 13 + colorTableBytes(bytes.u(10))
        var frames = 0
        fun skipSubBlocks(): Int {
            var dataSize = 0
            while (true) {
                val n = bytes.u(p++)
                if (n == 0) return dataSize
                require(n <= bytes.size - p) { "Truncated GIF sub-block" }
                dataSize += n
                p += n
            }
        }
        while (p < bytes.size) {
            when (bytes.u(p++)) {
                0x21 -> { // Extension label and its data sub-blocks.
                    bytes.u(p++)
                    skipSubBlocks()
                }
                0x2c -> { // Image descriptor, optional local table, LZW data.
                    val x = bytes.le16(p)
                    val y = bytes.le16(p + 2)
                    val w = bytes.le16(p + 4)
                    val h = bytes.le16(p + 6)
                    require(w > 0 && h > 0 && x + w <= width && y + h <= height)
                    p += 9 + colorTableBytes(bytes.u(p + 8))
                    require(bytes.u(p++) in 2..8) { "Invalid GIF LZW code size" }
                    require(skipSubBlocks() > 0) { "Missing GIF frame data" }
                    frames++
                    require(frames <= 256) { "Too many GIF frames" }
                }
                0x3b -> {
                    require(p == bytes.size && frames > 1) { "Non-animated or malformed GIF" }
                    return
                }
                else -> error("Unknown GIF block")
            }
        }
        error("Missing GIF trailer")
    }

    @Test fun allMediaFilesAreBoundedAndMatchCatalog() {
        val base = listOf(File("src/main/assets/bag_media"), File("app/src/main/assets/bag_media")).firstOrNull { it.isDirectory }
            ?: error("Cannot find bundled art directory")
        assertEquals(bagArt.size, bagArt.map { it.key }.distinct().size)
        assertTrue(licensedBagArt.count { !it.gif } >= 20)
        assertTrue(licensedBagArt.count { it.gif } >= 10)
        assertTrue(legacyBagArt.all { it.category == "BAG классика" })
        for (art in bagArt) {
            assertTrue(art.key, art.key.matches(Regex("(sticker_[a-z]+\\.png|gif_[a-z]+\\.gif)")))
            val f = File(base, art.key)
            assertTrue(art.key, f.isFile && f.length() in 1L..(512 * 1024L))
            val bytes = f.readBytes()
            try {
                if (art.gif) validateGif(bytes) else validatePng(bytes)
            } catch (e: Exception) {
                throw AssertionError("Invalid bundled media: ${art.key}", e)
            }
        }
        assertTrue(File(base, "FLUENT_LICENSE.txt").isFile)
        assertTrue(File(base, "NOTICE.txt").readText().contains("CC BY 4.0"))
    }
}

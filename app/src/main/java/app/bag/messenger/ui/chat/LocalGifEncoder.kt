package app.bag.messenger.ui.chat

import java.io.ByteArrayOutputStream

/**
 * Small, deterministic, offline GIF89a encoder. A fixed 6×6×6 color cube
 * plus grays and transparency gives stable color between pictures. LZW
 * literals are reset frequently, so code width never exceeds nine bits.
 * This deliberately favors bounded memory and a simple valid stream rather
 * than unbounded dictionary compression.
 */
internal object LocalGifEncoder {
    const val SIDE = 144
    const val MAX_FRAMES = 20
    const val MAX_BYTES = 512 * 1024

    internal fun colorIndex(argb: Int): Int {
        if ((argb ushr 24) < 128) return 255
        val r = (argb ushr 16) and 255
        val g = (argb ushr 8) and 255
        val b = argb and 255
        if (maxOf(r, g, b) - minOf(r, g, b) < 17) {
            val gray = (r + g + b) / 3
            return 216 + ((gray * 38 + 127) / 255).coerceIn(0, 38)
        }
        fun q(v: Int) = (v * 5 + 127) / 255
        return q(r) * 36 + q(g) * 6 + q(b)
    }

    fun encode(width: Int, height: Int, frames: List<IntArray>, delayCs: Int): ByteArray {
        require(width in 1..SIDE && height in 1..SIDE && frames.size in 2..MAX_FRAMES)
        require(delayCs in 8..100 && frames.all { it.size == width * height })
        val out = ByteArrayOutputStream()
        fun write(vararg values: Int) { values.forEach { out.write(it and 255) } }
        fun short(n: Int) = write(n, n ushr 8)
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        short(width); short(height)
        write(0xf7, 255, 0)
        for (r in 0..5) for (g in 0..5) for (b in 0..5) write(r * 51, g * 51, b * 51)
        for (i in 0..38) { val gray = i * 255 / 38; write(gray, gray, gray) }
        write(0, 0, 0) // index 255 = transparent
        // Netscape loop extension, 0 means infinite.
        write(0x21, 0xff, 11); out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        write(3, 1, 0, 0, 0)
        for (frame in frames) {
            write(0x21, 0xf9, 4, 9)
            short(delayCs); write(255, 0)
            write(0x2c); short(0); short(0); short(width); short(height); write(0)
            write(8) // LZW minimum code size.
            val codes = ByteArrayOutputStream()
            var bits = 0
            var count = 0
            fun put(code: Int) {
                bits = bits or (code shl count)
                count += 9
                while (count >= 8) {
                    codes.write(bits and 255); bits = bits ushr 8; count -= 8
                }
            }
            frame.forEachIndexed { i, pixel ->
                if (i % 200 == 0) put(256)
                put(colorIndex(pixel))
            }
            put(257)
            if (count > 0) codes.write(bits and 255)
            val bytes = codes.toByteArray()
            var p = 0
            while (p < bytes.size) {
                val n = minOf(255, bytes.size - p)
                out.write(n); out.write(bytes, p, n); p += n
            }
            write(0)
        }
        write(0x3b)
        return out.toByteArray().also { require(it.size <= MAX_BYTES) }
    }
}

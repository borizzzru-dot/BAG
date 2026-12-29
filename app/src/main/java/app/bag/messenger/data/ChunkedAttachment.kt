package app.bag.messenger.data

import app.bag.messenger.crypto.Crypto

/** Fixed plaintext chunks, authenticated to a message route, exact length and
 * index. No streaming cipher output is used before the AEAD tag is verified. */
internal object ChunkedAttachment {
    const val CHUNK = 256 * 1024
    const val OVERHEAD = 28
    fun count(size: Long): Int {
        require(size in 1..AttachmentStore.MAX_BYTES)
        return ((size + CHUNK - 1) / CHUNK).toInt()
    }
    fun length(size: Long, index: Int): Int {
        require(index in 0 until count(size))
        return minOf(CHUNK.toLong(), size - index.toLong() * CHUNK).toInt()
    }
    private fun aad(from: String, to: String, id: String, size: Long, index: Int) =
        "bag-file-chunk-v1|$from|$to|$id|$size|$index"
    fun seal(key: ByteArray, from: String, to: String, id: String, size: Long, index: Int, bytes: ByteArray): String {
        require(bytes.size == length(size,index))
        return Crypto.seal(key, aad(from,to,id,size,index), bytes)
    }
    fun open(key: ByteArray, from: String, to: String, id: String, size: Long, index: Int, enc: String): ByteArray? {
        val len = length(size,index)
        if (enc.length != 4 * ((len + OVERHEAD + 2) / 3)) return null
        return Crypto.open(key, aad(from,to,id,size,index), enc)?.takeIf { it.size == len }
    }
}

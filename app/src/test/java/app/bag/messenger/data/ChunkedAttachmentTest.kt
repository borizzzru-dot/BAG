package app.bag.messenger.data

import org.junit.Assert.*
import org.junit.Test

class ChunkedAttachmentTest {
    @Test fun countAndTail() {
        assertEquals(400,ChunkedAttachment.count(100L*1024*1024))
        val size=21L*1024*1024+123
        assertEquals(85,ChunkedAttachment.count(size))
        assertEquals(123,ChunkedAttachment.length(size,84))
        assertThrows(IllegalArgumentException::class.java){ChunkedAttachment.count(AttachmentStore.MAX_BYTES+1)}
        assertThrows(IllegalArgumentException::class.java){ChunkedAttachment.length(size,85)}
    }
    @Test fun authenticatedChunkCannotBeReorderedOrRetargeted() {
        val bytes=ByteArray(ChunkedAttachment.CHUNK){it.toByte()}
        val key=ByteArray(32){(it+1).toByte()}
        val size=26L*1024*1024+1
        val enc=ChunkedAttachment.seal(key,"sender","receiver","message-id",size,0,bytes)
        assertArrayEquals(bytes,ChunkedAttachment.open(key,"sender","receiver","message-id",size,0,enc))
        assertNull(ChunkedAttachment.open(key,"sender","receiver","message-id",size,1,enc))
        assertNull(ChunkedAttachment.open(key,"sender","receiver","other-id",size,0,enc))
        assertNull(ChunkedAttachment.open(key,"other","receiver","message-id",size,0,enc))
        assertNull(ChunkedAttachment.open(key,"sender","outsider","message-id",size,0,enc))
        assertNull(ChunkedAttachment.open(key,"sender","receiver","message-id",size+1,0,enc))
        val tampered=enc.toCharArray().apply{this[30]=if(this[30]=='A')'B' else 'A'}.concatToString()
        assertNull(ChunkedAttachment.open(key,"sender","receiver","message-id",size,0,tampered))
        assertNull(ChunkedAttachment.open(key,"sender","receiver","message-id",size,0,enc.dropLast(4)))
        val retry=ChunkedAttachment.seal(key,"sender","receiver","message-id",size,0,bytes)
        assertNotEquals(enc,retry)
    }
}

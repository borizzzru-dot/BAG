package app.bag.messenger.call

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CallKeyTest {
    @Test fun keyRoundTrip() {
        val k = newCallKey()
        assertEquals(32, k.size)
        assertArrayEquals(k, decodeCallKey(encodeCallKey(k)))
    }

    @Test fun keysDiffer() {
        assertEquals(false, newCallKey().contentEquals(newCallKey()))
    }

    @Test fun badKeysAreRejected() {
        assertNull(decodeCallKey(null)); assertNull(decodeCallKey("")); assertNull(decodeCallKey("не base64!!"))
        assertNull(decodeCallKey(encodeCallKey(ByteArray(16))))     // не 32 байта
        assertNotNull(decodeCallKey(encodeCallKey(ByteArray(32))))
    }
}

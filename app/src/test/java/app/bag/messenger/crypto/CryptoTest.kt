package app.bag.messenger.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CryptoTest {
    @Test fun bothSidesDeriveSameKeyAndDecrypt() {
        val a = Crypto.generateKeyPair(); val b = Crypto.generateKeyPair()
        val ka = Crypto.sharedKey(a.priv, b.pub); val kb = Crypto.sharedKey(b.priv, a.pub)
        assertArrayEquals(ka, kb)
        val s = Crypto.sealText(ka, "msg:a:b:1", "привет")
        assertEquals("привет", Crypto.openText(kb, "msg:a:b:1", s))
    }

    @Test fun tamperedOrWrongAadFails() {
        val a = Crypto.generateKeyPair(); val b = Crypto.generateKeyPair()
        val k = Crypto.sharedKey(a.priv, b.pub)
        val s = Crypto.sealText(k, "msg:a:b:1", "секрет")
        assertNull(Crypto.openText(k, "msg:a:b:2", s))
        val raw = Crypto.fromB64(s); raw[raw.size - 1] = (raw.last().toInt() xor 1).toByte()
        assertNull(Crypto.openText(k, "msg:a:b:1", Crypto.toB64(raw)))
        val c = Crypto.generateKeyPair()
        assertNull(Crypto.openText(Crypto.sharedKey(c.priv, b.pub), "msg:a:b:1", s))
    }

    @Test fun selfKeyWorksForSync() {
        val a = Crypto.generateKeyPair()
        val k = Crypto.sharedKey(a.priv, a.pub)
        assertEquals("x", Crypto.openText(k, "sync", Crypto.sealText(k, "sync", "x")))
    }

    @Test fun linkCodeGivesSameKeysAndHidesPrivateKey() {
        val code = Crypto.newLinkCode()
        assertTrue(Crypto.isValidCode(code))
        assertEquals(24, code.length)
        val k1 = Crypto.linkKeys(code); val k2 = Crypto.linkKeys(code.lowercase().replace("-", " "))
        assertEquals(k1.lid, k2.lid); assertEquals(64, k1.lid.length)
        assertArrayEquals(k1.key, k2.key)
        val other = Crypto.linkKeys(Crypto.newLinkCode())
        assertNotEquals(k1.lid, other.lid)
        val blob = Crypto.sealText(k1.key, "link", "PRIVATE")
        assertNull(Crypto.openText(other.key, "link", blob))
        assertEquals("PRIVATE", Crypto.openText(k2.key, "link", blob))
    }

    @Test fun safetyNumberIsSymmetric() {
        val a = Crypto.generateKeyPair(); val b = Crypto.generateKeyPair()
        assertEquals(Crypto.safetyNumber(a.pub, b.pub), Crypto.safetyNumber(b.pub, a.pub))
        assertNotEquals(Crypto.safetyNumber(a.pub, b.pub), Crypto.safetyNumber(a.pub, a.pub))
        assertTrue(a.pub.length in 80..200)
    }
}

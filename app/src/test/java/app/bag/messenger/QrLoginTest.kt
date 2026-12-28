package app.bag.messenger

import app.bag.messenger.crypto.Crypto
import app.bag.messenger.data.parseQrLogin
import app.bag.messenger.data.qrLoginError
import app.bag.messenger.data.sameServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Вход по QR: формат QR из BAG для Windows и общие с ним ключи (должны совпадать байт в байт, иначе вход не сработает). */
class QrLoginTest {
    // Так выглядит QR, который рисует Windows-версия
    private val windowsQr = "bag://login?c=I6L2EWYVHGV3J32HYM6S&s=wss%3A%2F%2Fbag.al29bag.site%3A8443"

    @Test fun parsesQrFromWindows() {
        val t = parseQrLogin(windowsQr)
        assertNotNull(t)
        assertEquals("I6L2EWYVHGV3J32HYM6S", t!!.code)
        assertEquals("wss://bag.al29bag.site:8443", t.serverUrl)
    }

    @Test fun toleratesCaseSpacesDashesAndLocalServers() {
        assertEquals("I6L2EWYVHGV3J32HYM6S", parseQrLogin("  BAG://login?c=i6l2-ewyv-hgv3-j32h-ym6s&s=wss%3A%2F%2Fx.test  ")!!.code)
        assertNull(parseQrLogin("bag://login?c=I6L2EWYVHGV3J32HYM6S&s=ws%3A%2F%2F127.0.0.1%3A19616"))
        assertEquals("wss://x.test", parseQrLogin("bag://login?s=https%3A%2F%2Fx.test%2F&c=I6L2EWYVHGV3J32HYM6S")!!.serverUrl)
    }

    @Test fun rejectsEverythingElse() {
        assertNull(parseQrLogin(null))
        assertNull(parseQrLogin(""))
        assertNull(parseQrLogin("bag://u/anya_1"))                                            // QR профиля
        assertNull(parseQrLogin("https://evil.example/login?c=I6L2EWYVHGV3J32HYM6S&s=wss://x.test"))
        assertNull(parseQrLogin("bag://login?c=SHORT&s=wss%3A%2F%2Fx.test"))                    // код не из 20 знаков
        assertNull(parseQrLogin("bag://login?c=I6L2EWYVHGV3J32HYM6S"))                          // нет сервера
        assertNull(parseQrLogin("bag://login?c=I6L2EWYVHGV3J32HYM6S&s="))
        assertNull(parseQrLogin("bag://login?c=I6L2EWYVHGV3J32HYM6SXX&s=wss%3A%2F%2Fx.test"))                // слишком длинный код
    }

    @Test fun serverComparisonIgnoresFormatting() {
        assertTrue(sameServer("wss://Bag.Example.com/", "https://bag.example.com"))
        assertTrue(sameServer("bag.example.com", "wss://bag.example.com"))
        assertFalse(sameServer("wss://bag.example.com", "wss://other.example.com"))
        assertFalse(sameServer("wss://bag.example.com/Abc", "wss://bag.example.com/abc"))
        assertFalse(sameServer("ws://bag.example.com", "ws://bag.example.com"))
    }

    @Test fun errorTextsAreHumanReadable() {
        assertTrue(qrLoginError("expired").contains("устарел"))
        assertTrue(qrLoginError("too-many").contains("5"))
        assertTrue(qrLoginError("timeout").contains("Нет ответа"))
        assertTrue(qrLoginError("weird").contains("weird"))
    }

    /** Значения посчитаны Windows-версией (desktop/src/core/crypto.js) для этого кода. */
    @Test fun linkKeysMatchWindowsAndOpenItsBlob() {
        val lk = Crypto.linkKeys("I6L2-EWYV-HGV3-J32H-YM6S")
        assertEquals("6cd9d3cf51be46c169d08ee6ad4fd8c5256aa5be37ea5b20acaebbc212327766", lk.lid)
        assertEquals("9ef61a1487108b4c588c6e5ed3869721466bf2d6952a6dfdc56966078f3074cc", lk.key.joinToString("") { "%02x".format(it) })
        assertEquals(lk.lid, Crypto.linkKeys(parseQrLogin(windowsQr)!!.code).lid)               // код из QR даёт тот же адрес на сервере
        val fromWindows = "Yy2nXIKrHFvIHGqVgC1/3Gne/+9ekWlrhYTb/KGtUqVjE4nNOjSRiiKigNslDWbvJBnfpc9OSm16zC6H"
        val plain = Crypto.openText(lk.key, "bag-link", fromWindows)
        assertEquals("привет с ПК", JSONObject(plain!!).getString("hello"))
    }
}

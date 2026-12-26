package app.bag.messenger.call

import org.junit.Assert.assertEquals
import org.junit.Test

class LinkQualityTest {
    @Test fun levelThresholds() {
        assertEquals(0, linkLevel(null, 0f, null))
        assertEquals(3, linkLevel(40, 0f, 5))
        assertEquals(2, linkLevel(250, 0f, 5))
        assertEquals(2, linkLevel(40, 5f, 5))
        assertEquals(1, linkLevel(500, 0f, 5))
        assertEquals(1, linkLevel(40, 12f, 5))
        assertEquals(1, linkLevel(40, 0f, 120))
    }

    @Test fun speedAndLossFromCounterDifference() {
        val m = LinkMeter()
        val first = m.update(LinkRaw(rttMs = 30, bytesIn = 1_000_000, bytesOut = 500_000, lost = 0, received = 1000), 10_000)
        assertEquals(0, first.inKbps)                    // первого снимка мало для скорости
        val second = m.update(LinkRaw(rttMs = 30, bytesIn = 1_250_000, bytesOut = 625_000, lost = 10, received = 1990, res = "1280×720", fps = 30), 12_000)
        assertEquals(1000, second.inKbps)                // 250 000 байт за 2 с = 1000 кбит/с
        assertEquals(500, second.outKbps)
        assertEquals(1.0f, second.lossPct, 0.01f)        // 10 из 1000 за интервал
        assertEquals(3, second.level)
        assertEquals("1280×720", second.res)
    }

    @Test fun resetOfCountersDoesNotGiveNegativeValues() {
        val m = LinkMeter()
        m.update(LinkRaw(bytesIn = 9_000_000, bytesOut = 9_000_000, lost = 50, received = 5000), 1_000)
        val q = m.update(LinkRaw(bytesIn = 1000, bytesOut = 1000, lost = 0, received = 10), 3_000)
        assertEquals(0, q.inKbps); assertEquals(0, q.outKbps); assertEquals(0f, q.lossPct, 0f)
    }

    @Test fun heavyLossIsBad() {
        val m = LinkMeter()
        m.update(LinkRaw(rttMs = 50, received = 0), 0)
        val q = m.update(LinkRaw(rttMs = 50, lost = 200, received = 800), 2_000)
        assertEquals(20f, q.lossPct, 0.01f)
        assertEquals(1, q.level)
    }
}

class QualityHintTest {
    @Test fun noHintWhenGoodOrUnknown() {
        org.junit.Assert.assertNull(qualityHint(LinkQuality(level = 0), false))
        org.junit.Assert.assertNull(qualityHint(LinkQuality(rttMs = 30, level = 3), false))
    }

    @Test fun hintNamesTheReason() {
        val loss = qualityHint(LinkQuality(rttMs = 30, lossPct = 9.5f, level = 1), false)!!
        assertEquals(true, loss.contains("9.5%"))
        val slow = qualityHint(LinkQuality(rttMs = 450, level = 1), true)!!
        assertEquals(true, slow.contains("450 мс") && slow.contains("через сервер"))
        val direct = qualityHint(LinkQuality(rttMs = 450, level = 1), false)!!
        assertEquals(false, direct.contains("через сервер"))
    }
}

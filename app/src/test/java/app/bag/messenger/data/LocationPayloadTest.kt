package app.bag.messenger.data

import org.junit.Assert.*
import org.junit.Test

class LocationPayloadTest {
    @Test fun generatedLocationRemainsCompatibleAndHasSafeDisplay() {
        val point = BagLocation(55.7558, 37.6176)
        val text = "📍 Геопозиция\n55.755800, 37.617600\nhttps://www.openstreetmap.org/?mlat=55.755800&mlon=37.617600#map=16/55.755800/37.617600"
        assertEquals(text, point.message())
        assertEquals(point, parseBagLocation(text))
        assertEquals("Геопозиция", locationDisplayText(text))
        assertEquals("Геопозиция", Message("x", "peer", false, text, 1, MsgStatus.DELIVERED).preview())
        val photo = Attachment("photo", name = "location-map.png", mime = "image/png")
        assertEquals("Геопозиция", Message("x", "peer", false, text, 1, MsgStatus.DELIVERED, att = photo).preview())
    }

    @Test fun arbitraryLinksAndInvalidCoordinatesAreNeverLocationCommands() {
        val valid = BagLocation(55.7558, 37.6176).message()
        assertNull(parseBagLocation(valid.replace("www.openstreetmap.org", "evil.example")))
        assertNull(parseBagLocation(valid.replace("55.755800", "99.000000")))
        assertNull(parseBagLocation(valid.replace("55.755800", "NaN")))
        assertNull(parseBagLocation(valid + "\nOther text"))
        assertNull(parseBagLocation("📍 Геопозиция\n0, 0\nhttps://example.org/"))
        assertEquals("Hello", locationDisplayText("Hello"))
    }

    @Test fun allVisibleTilesBoundedAndOnlyIntegerTileIndicesLeaveDevice() {
        for (latitude in listOf(-85.051, -60.0, 0.0, 55.7558, 85.051)) {
            for (longitude in listOf(-180.0, -179.999, 0.0, 37.6176, 179.999, 180.0)) {
                val viewport = locationViewport(BagLocation(latitude, longitude))!!
                assertTrue(viewport.tiles.size in 1..6)
                assertTrue(viewport.pinX in 0f..LOCATION_MAP_WIDTH.toFloat())
                assertTrue(viewport.pinY in 0f..LOCATION_MAP_HEIGHT.toFloat())
                for (tile in viewport.tiles) {
                    assertTrue(tile.x in 0 until (1 shl LOCATION_TILE_ZOOM))
                    assertTrue(tile.y in 0 until (1 shl LOCATION_TILE_ZOOM))
                    assertTrue(tile.url().matches(Regex("https://tile\\.openstreetmap\\.org/14/[0-9]+/[0-9]+\\.png")))
                }
                // Every pixel of the requested viewport is accounted for.
                for ((x, y) in listOf(0 to 0, LOCATION_MAP_WIDTH - 1 to 0, 0 to LOCATION_MAP_HEIGHT - 1,
                    LOCATION_MAP_WIDTH - 1 to LOCATION_MAP_HEIGHT - 1)) {
                    assertTrue(viewport.tiles.any { x in it.left until it.left + 256 && y in it.top until it.top + 256 })
                }
            }
        }
        assertNull(locationViewport(BagLocation(90.0, 0.0)))
        assertNull(locationViewport(BagLocation(-90.0, 0.0)))
    }
}

package app.bag.messenger.ui.chat

import org.junit.Assert.*
import org.junit.Test

class GardenPayloadsTest {
    @Test fun coordinateParsingIsBoundedAndLocaleAgnostic() {
        assertEquals(55.75 to 37.62, gardenCoordinates("55,75", "37.62"))
        assertEquals(-90.0 to 180.0, gardenCoordinates("-90", "180"))
        assertNull(gardenCoordinates("91", "0"))
        assertNull(gardenCoordinates("0", "-181"))
        assertNull(gardenCoordinates("NaN", "0"))
        assertNull(gardenCoordinates("0", "Infinity"))
    }

    @Test fun locationPayloadUsesOrdinaryInteroperableTextAndHttpsLink() {
        val message = gardenLocationMessage(55.75, 37.62)
        assertTrue(message.contains("55.750000, 37.620000"))
        assertTrue(message.contains("https://www.openstreetmap.org/?mlat=55.750000&mlon=37.620000"))
    }

    @Test fun articleValidatesTitleContentLengthAndLinkScheme() {
        assertEquals("📝 Hello\n\nText\n\nhttps://example.org/a", gardenArticleMessage("Hello", "Text", "https://example.org/a"))
        assertNull(gardenArticleMessage("", "Body", ""))
        assertNull(gardenArticleMessage("Title", "", ""))
        assertNull(gardenArticleMessage("Title", "Body", "javascript:alert(1)"))
        assertNull(gardenArticleMessage("Title", "Body", "https://"))
        assertNull(gardenArticleMessage("Title", "Body", "https://user:pass@example.org"))
        assertNull(gardenArticleMessage("Title", "x".repeat(5000), ""))
    }
}

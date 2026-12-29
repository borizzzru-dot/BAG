package app.bag.messenger.ui.chat

import java.io.File
import javax.imageio.ImageIO
import org.junit.Assert.*
import org.junit.Test

class BagArtCatalogTest {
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
            ImageIO.createImageInputStream(f).use { stream ->
                val readers = ImageIO.getImageReaders(stream)
                assertTrue(art.key, readers.hasNext())
                val reader = readers.next()
                try {
                    reader.input = stream
                    assertEquals(art.key, if (art.gif) "gif" else "png", reader.formatName.lowercase())
                    assertTrue(art.key, reader.getWidth(0) in 1..512 && reader.getHeight(0) in 1..512)
                    if (art.gif) assertTrue(art.key, reader.getNumImages(true) > 1)
                    assertNotNull(art.key, reader.read(0))
                } finally { reader.dispose() }
            }
        }
        assertTrue(File(base, "FLUENT_LICENSE.txt").isFile)
        assertTrue(File(base, "NOTICE.txt").readText().contains("CC BY 4.0"))
    }
}

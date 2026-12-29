package app.bag.messenger.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AttachmentDockTest {
    @Test fun attachmentSheetOnlySnapsOnceAfterDrag() {
        assertEquals(.60f, attachmentSheetSnap(.60f, 15f, 54f), 0f)
        assertEquals(1f, attachmentSheetSnap(.60f, -80f, 54f), 0f)
        assertEquals(1f, attachmentSheetSnap(1f, -300f, 54f), 0f)
        assertEquals(.60f, attachmentSheetSnap(1f, 100f, 54f), 0f)
        assertEquals(0f, attachmentSheetSnap(.60f, 100f, 54f), 0f)
    }
    @Test fun taskChecklistUsesPortableMessageAndBounds() {
        assertNull(taskChecklistMessage("До завтра", "  \n "))
        assertEquals("Покупки\n☐ Молоко\n☐ Хлеб", taskChecklistMessage("Покупки", "Молоко\n\n Хлеб "))
        assertEquals("Задачи\n☐ Проверить", taskChecklistMessage("", "Проверить"))
        val lines = (1..100).joinToString("\n") { "Задача $it" }
        assertEquals(36, taskChecklistMessage("План", lines)!!.lines().size)
    }
}

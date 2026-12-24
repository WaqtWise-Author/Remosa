package app.remosa.core.files

import app.remosa.core.wifi.ServerMessage
import app.remosa.core.wifi.ServerMessages
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The same bytes as in the tests of the PC's side. */
class FileCodecTest {

    private fun bytes(vararg values: Any): ByteArray = values.flatMap {
        when (it) {
            is Int -> listOf(it.toByte())
            is String -> it.toByteArray().toList()
            else -> error("$it")
        }
    }.toByteArray()

    private val page = bytes(
        0x87, 7, 0, 1, 0, 3, 0,
        1, 2, 1, 0, 0, 0, 0, 0, 0, 5, 0, "a.mkv", 0, 0,
        3, 255, 255, 255, 255, 255, 255, 255, 255, 1, 0, "D", 4, 0, "C:\\D",
    )

    @Test
    fun `requests have the layout the PC reads`() {
        assertArrayEquals(bytes(0x17, 7, 2, 1, 5, 0, "C:\\é"), FileCodec.list(7, 0x0102, "C:\\é"))
        assertArrayEquals(bytes(0x18, 8, 4, 0, "D:\\a"), FileCodec.open(8, "D:\\a"))
    }

    @Test
    fun `a part of a folder is read`() {
        val expected = FilesPage(
            7, FileStatus.DONE, 1, 3,
            listOf(PcFile(FileKind.FILE, "a.mkv", 258), PcFile(FileKind.PLACE, "D", null, "C:\\D")),
        )
        assertEquals(ServerMessage.Files(expected), ServerMessages.parse(page, page.size, 0))
        val opened = bytes(0x88, 8, 4)
        assertEquals(ServerMessage.Opened(FileOpened(8, FileStatus.NOTHING_OPENS_IT)), ServerMessages.parse(opened, 3, 0))
    }

    @Test
    fun `what is cut short is refused and what is unknown is a failure`() {
        for (length in 1 until page.size) {
            val whole = length == 7 || length == 25
            if (!whole) assertNull("$length", FileCodec.parsePage(page, length))
        }
        assertNull(FileCodec.parseOpened(bytes(0x88, 1), 2))
        assertEquals(FileStatus.FAILED, FileCodec.parseOpened(bytes(0x88, 1, 200), 3)!!.status)
    }
}

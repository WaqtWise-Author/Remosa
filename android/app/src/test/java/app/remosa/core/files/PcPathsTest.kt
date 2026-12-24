package app.remosa.core.files

import org.junit.Assert.assertEquals
import org.junit.Test

class PcPathsTest {

    private val places = listOf(
        PcFile(FileKind.DRIVE, "C:", path = "C:\\"),
        PcFile(FileKind.DRIVE, "D:", path = "D:\\"),
        PcFile(FileKind.PLACE, "Desktop", path = "C:\\Users\\Sam\\Desktop"),
    )

    private fun names(path: String) = PcPaths.crumbs(path, places).map { it.name }

    @Test
    fun `the way to a folder begins at its drive`() {
        assertEquals(
            listOf(Crumb("D:", "D:\\"), Crumb("Movies", "D:\\Movies"), Crumb("2026", "D:\\Movies\\2026")),
            PcPaths.crumbs("D:\\Movies\\2026", places),
        )
        assertEquals(listOf(Crumb("D:", "D:\\")), PcPaths.crumbs("D:\\", places))
        assertEquals(emptyList<Crumb>(), PcPaths.crumbs("", places))
    }

    @Test
    fun `under the desktop it begins there`() {
        assertEquals(
            listOf(Crumb("Desktop", "C:\\Users\\Sam\\Desktop"), Crumb("Work", "C:\\Users\\Sam\\Desktop\\Work")),
            PcPaths.crumbs("C:\\Users\\Sam\\Desktop\\Work", places),
        )
        assertEquals(listOf("C:", "Users", "Sam", "Desktop2"), names("C:\\Users\\Sam\\Desktop2"))
        assertEquals(listOf("C:", "Users"), names("C:\\Users"))
    }

    @Test
    fun `going up ends where the way begins`() {
        assertEquals("D:\\Movies", PcPaths.above("D:\\Movies\\2026", places))
        assertEquals("D:\\", PcPaths.above("D:\\Movies", places))
        assertEquals("", PcPaths.above("D:\\", places))
        assertEquals("", PcPaths.above("C:\\Users\\Sam\\Desktop", places))
    }

    @Test
    fun `a file is in its folder unless it says where it is`() {
        val film = PcFile(FileKind.FILE, "a.mkv")
        assertEquals("D:\\a.mkv", PcPaths.of("D:\\", film))
        assertEquals("D:\\Movies\\a.mkv", PcPaths.of("D:\\Movies", film))
        assertEquals("C:\\Users\\Sam\\Desktop", PcPaths.of("", places[2]))
    }
}

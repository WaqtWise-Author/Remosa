package app.remosa.core.files

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** Looking through a PC's folders, with a PC that loses packets, is slow or says no. */
class FilesClientTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private data class Asked(val type: Byte, val request: Int, val offset: Int, val path: String)

    private val asked = CopyOnWriteArrayList<Asked>()
    private val results = CopyOnWriteArrayList<OpenResult>()

    /** What the PC does with a request. */
    @Volatile private var pc: (Asked) -> Unit = {}

    private val client = FilesClient(scope, FilesClient.Timing(askAgainMs = 30, giveUpMs = 400)) { message ->
        val from = ByteBuffer.wrap(message).order(ByteOrder.LITTLE_ENDIAN)
        val type = from.get()
        val request = from.get().toInt() and 0xFF
        val offset = if (type == FileCodec.LIST) from.short.toInt() else 0
        val path = ByteArray(from.short.toInt()).also { from.get(it) }
        Asked(type, request, offset, String(path)).let { asked += it; pc(it) }
    }

    private val places = listOf(PcFile(FileKind.DRIVE, "D:", path = "D:\\"))
    private val films = (0 until 25).map { PcFile(FileKind.FILE, "film $it.mkv", it.toLong()) }
    private val folders = mutableMapOf("" to places, "D:\\" to listOf(PcFile(FileKind.FOLDER, "Films", 25)), "D:\\Films" to films)

    /** Ten entries at a time. */
    private fun answer(it: Asked) {
        val all = folders[it.path]
        client.onPage(
            if (all == null) FilesPage(it.request, FileStatus.NOT_FOUND, it.offset, 0, emptyList())
            else FilesPage(it.request, FileStatus.DONE, it.offset, all.size, all.drop(it.offset).take(10)),
        )
    }

    @Before
    fun setUp() {
        pc = ::answer
        scope.launch(Dispatchers.Unconfined) { client.results.collect { results += it } }
    }

    @After
    fun tearDown() = scope.cancel()

    private fun await(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("timed out waiting for $what: ${client.view.value}")
            Thread.sleep(2)
        }
    }

    private fun arrived(path: String) = await("\"$path\"") { client.view.value.let { it.path == path && !it.loading } }

    private fun goTo(path: String) {
        client.go(path)
        arrived(path)
    }

    @Test
    fun `it begins with the drives`() {
        client.show()
        arrived("")
        assertEquals(places, client.view.value.places)
        assertEquals(places, client.view.value.entries)
    }

    @Test
    fun `a folder that comes in parts is put together, also when packets get lost`() {
        val lost = AtomicInteger()
        pc = { if (lost.incrementAndGet() % 2 == 0) answer(it) }
        goTo("D:\\Films")
        assertEquals(films, client.view.value.entries)
    }

    @Test
    fun `an answer that comes twice or late is not mistaken for another`() {
        pc = { answer(it); answer(it); client.onPage(FilesPage(it.request - 1, FileStatus.DONE, it.offset, 1, places)) }
        goTo("D:\\Films")
        assertEquals(films, client.view.value.entries)
    }

    @Test
    fun `the folder that was tapped last is the one that shows`() {
        pc = { if (it.path == "") Unit else answer(it) }
        client.go("")
        client.go("D:\\Films")
        arrived("D:\\Films")
        Thread.sleep(60)
        assertEquals(films, client.view.value.entries)
        assertEquals("D:\\Films", client.view.value.path)
    }

    @Test
    fun `going up shows at once what was there, and then what is there now`() {
        goTo("")
        goTo("D:\\")
        goTo("D:\\Films")
        val now = listOf(PcFile(FileKind.FOLDER, "Films", 25), PcFile(FileKind.FOLDER, "New"))
        val before = folders.put("D:\\", now)
        pc = {}
        client.up()
        assertEquals("D:\\", client.view.value.path)
        assertEquals(before, client.view.value.entries)
        pc = ::answer
        await("the new folder") { client.view.value.entries == now }
        client.up()
        assertEquals("", client.view.value.path)
    }

    @Test
    fun `a folder that is gone, and a PC that is silent, are told apart`() {
        goTo("D:\\nothing")
        assertEquals(FileProblem.Refused(FileStatus.NOT_FOUND), client.view.value.problem)
        assertNull(client.view.value.entries)
        pc = {}
        goTo("D:\\")
        assertEquals(FileProblem.NoAnswer, client.view.value.problem)
        // The way out of either.
        pc = ::answer
        goTo("D:\\")
        assertNull(client.view.value.problem)
    }

    @Test
    fun `a file is opened with one request however often it is sent`() {
        goTo("D:\\Films")
        asked.clear()
        pc = { if (asked.size == 3) client.onOpened(FileOpened(it.request, FileStatus.DONE)) }
        client.open(films[2])
        assertEquals("D:\\Films\\film 2.mkv", client.view.value.opening)
        // An impatient second tap.
        client.open(films[2])
        await("the result") { results.isNotEmpty() }
        assertEquals(listOf(OpenResult("film 2.mkv", null)), results)
        assertNull(client.view.value.opening)
        assertEquals(1, asked.map { it.request }.distinct().size)
        assertTrue(asked.all { it.type == FileCodec.OPEN && it.path == "D:\\Films\\film 2.mkv" })
    }

    @Test
    fun `why a file did not open is said`() {
        goTo("D:\\Films")
        pc = { client.onOpened(FileOpened(it.request, FileStatus.NOTHING_OPENS_IT)) }
        client.open(films[0])
        await("the first result") { results.size == 1 }
        pc = {}
        await("room for another") { client.view.value.opening == null }
        client.open(films[1])
        await("the second result") { results.size == 2 }
        assertEquals(listOf(FileProblem.Refused(FileStatus.NOTHING_OPENS_IT), FileProblem.NoAnswer), results.map { it.problem })
    }

    @Test
    fun `after a new connection an unanswered file is not asked for again`() {
        goTo("D:\\Films")
        pc = {}
        client.open(films[0])
        await("the request") { asked.any { it.type == FileCodec.OPEN } }
        client.reconnected()
        assertEquals(listOf(OpenResult("film 0.mkv", FileProblem.NoAnswer)), results)
        Thread.sleep(40)
        asked.clear()
        Thread.sleep(80)
        assertTrue(asked.isEmpty())
        assertNull(client.view.value.opening)
    }

    @Test
    fun `nothing of one PC shows for another`() {
        goTo("")
        goTo("D:\\Films")
        client.forget()
        assertEquals(FilesView(), client.view.value)
        pc = {}
        client.go("D:\\Films")
        assertNull(client.view.value.entries)
        assertFalse(client.view.value.places.isNotEmpty())
    }
}

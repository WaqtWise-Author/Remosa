package app.remosa.core.screen

import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList

/** Receiving the PC's screen, with real JPEGs and what a network does to packets. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class ScreenClientTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sent = CopyOnWriteArrayList<ByteArray>()

    // Asking happens once at the start and then hardly ever, so that a test sees only what it caused.
    private val client = ScreenClient(scope, ScreenClient.Timing(watchEveryMs = 60_000, askAgainMs = 60_000)) { sent += it }

    @After
    fun tearDown() {
        client.shutdown()
        scope.cancel()
    }

    private fun sentOf(type: Byte) = sent.filter { it[0] == type }

    private fun await(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("timed out waiting for $what")
            Thread.sleep(2)
        }
    }

    private fun jpeg(color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
    }

    /** Two rows of three tiles, of 32 pixels each. */
    private fun info(stream: Int = 1, state: ScreenState = ScreenState.SHOWING) = ScreenInfo(stream, state, 96, 64, 32, 0, 2)

    private fun tile(seq: Long, index: Int, data: ByteArray, version: Int = 1, part: Int = 0, parts: Int = 1, stream: Int = 1) =
        ScreenTile(stream, seq, index, version, part, parts, data)

    private fun started() {
        client.start(1920)
        await("the first question") { sentOf(ScreenCodec.WATCH).isNotEmpty() }
        client.onInfo(info())
    }

    private fun colorOf(index: Int): Int = client.view.value.picture!!.bitmap.getPixel(index % 3 * 32 + 16, index / 3 * 32 + 16)

    private fun isAbout(expected: Int, actual: Int) =
        listOf(Color.red(expected) - Color.red(actual), Color.green(expected) - Color.green(actual), Color.blue(expected) - Color.blue(actual))
            .all { kotlin.math.abs(it) < 12 }

    private fun awaitColor(index: Int, color: Int) = await("tile $index") { isAbout(color, colorOf(index)) }

    @Test
    fun `a tile is drawn in its place`() {
        started()
        client.onTile(tile(0, 4, jpeg(Color.RED)))
        awaitColor(4, Color.RED)
        assertEquals("the others are untouched", 0, colorOf(1))
    }

    @Test
    fun `going from one view of the screen to another does not stop the watching`() {
        started()
        // The full view opens before the page behind it is gone.
        client.start(1920)
        client.stop()
        assertTrue(client.view.value.watching)
        assertEquals(0, sentOf(ScreenCodec.STOP).size)

        client.stop()
        assertEquals(1, sentOf(ScreenCodec.STOP).size)
        client.stop()
        assertEquals("nothing is left to stop", 1, sentOf(ScreenCodec.STOP).size)
    }

    @Test
    fun `the parts of a tile may come in any order, and twice`() {
        started()
        val whole = jpeg(Color.BLUE)
        val cut = whole.size / 2
        client.onTile(tile(1, 0, whole.copyOfRange(cut, whole.size), part = 1, parts = 2))
        client.onTile(tile(1, 0, whole.copyOfRange(cut, whole.size), part = 1, parts = 2))
        assertEquals(0, client.view.value.picture!!.drawn.value)
        client.onTile(tile(0, 0, whole.copyOfRange(0, cut), part = 0, parts = 2))
        awaitColor(0, Color.BLUE)
    }

    @Test
    fun `parts of two pictures are never mixed, and a late one does not come back`() {
        started()
        val old = jpeg(Color.RED)
        val new = jpeg(Color.GREEN)
        client.onTile(tile(0, 0, old.copyOfRange(0, 100), version = 0xFFFF, part = 0, parts = 2))
        // The count of versions has started over: 0 is newer than 65535.
        client.onTile(tile(2, 0, new, version = 0))
        client.onTile(tile(1, 0, old.copyOfRange(100, old.size), version = 0xFFFF, part = 1, parts = 2))
        client.onTile(tile(3, 0, old, version = 0xFFFF))
        client.onTile(tile(4, 1, jpeg(Color.BLUE)))
        awaitColor(1, Color.BLUE)
        assertTrue(isAbout(Color.GREEN, colorOf(0)))
    }

    @Test
    fun `a tile that is no picture, or outside of it, does no harm`() {
        started()
        client.onTile(tile(0, 0, byteArrayOf(1, 2, 3)))
        client.onTile(tile(1, 6, jpeg(Color.RED)))
        client.onTile(tile(2, 5, jpeg(Color.GREEN)))
        awaitColor(5, Color.GREEN)
    }

    @Test
    fun `what arrived is acknowledged, and what did not is left out`() {
        started()
        for (seq in listOf(0L, 1L, 3L)) client.onTile(tile(seq, 0, byteArrayOf(1), version = seq.toInt()))
        await("an acknowledgement of packet 3") { sentOf(ScreenCodec.ACK).any { it[2].toInt() == 3 } }
        val ack = sentOf(ScreenCodec.ACK).last()
        assertEquals(1, ack[1].toInt())
        assertEquals("3, 1 and 0, but not 2", 0b1101, ack[6].toInt())
        assertTrue("nothing before the first packet", ack.drop(7).all { it.toInt() == 0 })
    }

    @Test
    fun `an old acknowledgement is not repeated for packets of a later round`() {
        started()
        client.onTile(tile(5, 0, byteArrayOf(1)))
        client.onTile(tile(261, 0, byteArrayOf(1)))
        await("an acknowledgement of packet 261") { sentOf(ScreenCodec.ACK).any { it[2].toInt() == 5 && it[3].toInt() == 1 } }
        val ack = sentOf(ScreenCodec.ACK).last()
        assertEquals("only 261 itself", 1, ack.drop(6).sumOf { Integer.bitCount(it.toInt() and 0xFF) })
    }

    @Test
    fun `many packets are acknowledged without waiting, and not one by one`() {
        started()
        for (seq in 0L until 64) client.onTile(tile(seq, 0, byteArrayOf(1), version = seq.toInt()))
        await("the last packet") { sentOf(ScreenCodec.ACK).any { it[2].toInt() == 63 } }
        assertTrue("${sentOf(ScreenCodec.ACK).size}", sentOf(ScreenCodec.ACK).size in 8..24)
    }

    @Test
    fun `packets of a stream nobody told of are not drawn, but asked about`() {
        started()
        Thread.sleep(200)
        client.onTile(tile(0, 0, jpeg(Color.RED), stream = 2))
        client.onTile(tile(1, 1, jpeg(Color.RED), stream = 2))
        assertEquals("once at the start, once now", 2, sentOf(ScreenCodec.WATCH).size)
        assertTrue(sentOf(ScreenCodec.ACK).isEmpty())
        assertEquals(0, client.view.value.picture!!.drawn.value)
    }

    @Test
    fun `a new stream starts with an empty picture, the same one keeps it`() {
        started()
        val first = client.view.value.picture
        client.onInfo(info())
        assertSame(first, client.view.value.picture)
        client.onInfo(info(stream = 2))
        assertNotSame(first, client.view.value.picture)
    }

    @Test
    fun `while the PC is locked the last picture stays`() {
        started()
        val picture = client.view.value.picture
        client.onInfo(ScreenInfo(1, ScreenState.LOCKED, 0, 0, 0, 0, 1))
        assertEquals(ScreenState.LOCKED, client.view.value.state)
        assertSame(picture, client.view.value.picture)
    }

    @Test
    fun `after a new connection an old number is not taken for the old stream`() {
        started()
        val before = client.view.value.picture
        client.reconnected()
        assertSame("nothing goes dark meanwhile", before, client.view.value.picture)
        val watches = sentOf(ScreenCodec.WATCH)
        assertNotEquals("the PC is told to start afresh", watches.first()[4], watches.last()[4])
        client.onInfo(info(stream = 1))
        assertNotSame(before, client.view.value.picture)
    }

    @Test
    fun `the pointer of the stream that is shown is known`() {
        started()
        client.onCursor(ScreenCursor(9, true, 0.1f, 0.1f))
        assertNull(client.cursor.value)
        client.onCursor(ScreenCursor(1, true, 0.5f, 0.5f))
        assertEquals(0.5f, client.cursor.value!!.x, 0f)
    }

    @Test
    fun `stopping tells the PC, forgets the picture, and ignores what still comes`() {
        started()
        client.stop()
        assertEquals(1, sentOf(ScreenCodec.STOP).size)
        client.onInfo(info())
        client.onTile(tile(0, 0, jpeg(Color.RED)))
        assertEquals(ScreenView(), client.view.value)
        client.stop()
        assertEquals("only said once", 1, sentOf(ScreenCodec.STOP).size)
        assertFalse(client.view.value.watching)
    }

    @Test
    fun `the PC is asked again and again, for the monitor that was chosen`() {
        val often = ScreenClient(scope, ScreenClient.Timing(watchEveryMs = 20, askAgainMs = 10)) { sent += it }
        often.start(1280)
        await("three questions") { sentOf(ScreenCodec.WATCH).size >= 3 }
        often.showMonitor(1)
        await("the other monitor") { sentOf(ScreenCodec.WATCH).last()[3].toInt() == 1 }
        often.shutdown()
    }
}

package app.remosa.core.screen

import app.remosa.core.wifi.ServerMessage
import app.remosa.core.wifi.ServerMessages
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The bytes, written out by hand from the protocol: the PC's side has the same ones in its own tests. */
class ScreenCodecTest {

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
    private fun parse(b: ByteArray, len: Int = b.size) = ServerMessages.parse(b, len, nowMs = 0)

    @Test
    fun `asking for the screen says how wide, which monitor and which spell of watching`() {
        assertArrayEquals(bytes(0x13, 0x80, 0x07, 1, 200), ScreenCodec.watch(1920, 1, 200))
        assertArrayEquals(bytes(0x14), ScreenCodec.stop())
    }

    @Test
    fun `an acknowledgement has a bit for each of the latest packets`() {
        val arrived = setOf(300L, 298L, 292L, 45L)
        val ack = ScreenCodec.ack(7, 300) { it in arrived }
        assertEquals(6 + 32, ack.size)
        assertArrayEquals(bytes(0x15, 7, 0x2C, 1, 0, 0, 0b0000_0101, 0b0000_0001), ack.copyOf(8))
        // 300 - 45 = 255: the very last bit.
        assertEquals(0x80.toByte(), ack.last())
    }

    @Test
    fun `what is shown is read`() {
        val info = bytes(0x83, 5, 0, 0x80, 0x07, 0x38, 0x04, 0xC0, 0, 1, 2)
        assertEquals(ServerMessage.Screen(ScreenInfo(5, ScreenState.SHOWING, 1920, 1080, 192, 1, 2)), parse(info))
        assertNull("cut short", parse(info, info.size - 1))
    }

    @Test
    fun `a picture that makes no sense is refused, but a locked PC has none and need not`() {
        assertNull(parse(bytes(0x83, 5, 0, 0, 0, 0x38, 0x04, 0xC0, 0, 0, 1)))
        assertNull("tiles of nothing", parse(bytes(0x83, 5, 0, 0x80, 0x07, 0x38, 0x04, 0, 0, 0, 1)))
        assertNull("too large for memory", parse(bytes(0x83, 5, 0, 0, 0x40, 0, 0x40, 0xC0, 0, 0, 1)))
        assertNull("a state that does not exist", parse(bytes(0x83, 5, 9, 0x80, 0x07, 0x38, 0x04, 0xC0, 0, 0, 1)))
        assertEquals(ScreenState.LOCKED, (parse(bytes(0x83, 0, 1, 0, 0, 0, 0, 0, 0, 0, 1)) as ServerMessage.Screen).info.state)
    }

    @Test
    fun `a tile keeps its own copy of the picture`() {
        val packet = bytes(0x84, 5, 0xFE, 0xFF, 0xFF, 0xFF, 0x2C, 1, 0xFF, 0xFF, 1, 3, 0xAA, 0xBB, 0)
        val tile = (parse(packet, packet.size - 1) as ServerMessage.Tile).packet
        packet.fill(0)
        assertEquals(listOf(5L, 0xFFFF_FFFEL, 300L, 0xFFFFL, 1L, 3L), listOf(tile.stream.toLong(), tile.seq, tile.tile.toLong(), tile.version.toLong(), tile.part.toLong(), tile.parts.toLong()))
        assertArrayEquals(bytes(0xAA, 0xBB), tile.data)
    }

    @Test
    fun `a tile without a picture, or with a part too many, is refused`() {
        assertNull(parse(bytes(0x84, 5, 1, 0, 0, 0, 0, 0, 0, 0, 0, 1)))
        assertNull(parse(bytes(0x84, 5, 1, 0, 0, 0, 0, 0, 0, 0, 1, 1, 0xAA)))
        assertNull(parse(bytes(0x84, 5, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xAA)))
    }

    @Test
    fun `the pointer's place is a part of the monitor`() {
        val cursor = (parse(bytes(0x85, 5, 1, 0, 0x80, 0, 0x40)) as ServerMessage.Cursor).cursor
        assertEquals(ScreenCursor(5, true, 0.5f, 0.25f), cursor)
        assertTrue(!(parse(bytes(0x85, 5, 0, 0, 0, 0, 0)) as ServerMessage.Cursor).cursor.visible)
        assertNull(parse(bytes(0x85, 5, 1, 0, 0x80, 0)))
    }
}

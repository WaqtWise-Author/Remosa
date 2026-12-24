package app.remosa.core.screen

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Whether the PC's screen can be seen. */
enum class ScreenState {
    SHOWING,

    /** Windows shows the page for the PIN or an administrator prompt, which no program may see. */
    LOCKED,

    /** Another phone is watching. */
    BUSY,
    UNAVAILABLE,
}

/**
 * What is being shown. The picture is cut into squares of [tile] pixels, numbered row by row from the top left. A
 * new [stream] means that the picture starts afresh: what is known of the one before is of no use any more.
 */
data class ScreenInfo(
    val stream: Int,
    val state: ScreenState,
    val width: Int,
    val height: Int,
    val tile: Int,
    val monitor: Int,
    val monitors: Int,
)

/** One packet's worth of a tile's JPEG. */
class ScreenTile(
    val stream: Int,
    /** Numbers the packets of a stream; it is what gets acknowledged. */
    val seq: Long,
    val tile: Int,
    /** Counts what the tile has shown (and starts over at 65536), so that two pictures are never mixed. */
    val version: Int,
    val part: Int,
    val parts: Int,
    val data: ByteArray,
)

/** Where the pointer is, as a fraction of the monitor. */
data class ScreenCursor(val stream: Int, val visible: Boolean, val x: Float, val y: Float)

/**
 * Wire format of the screen messages (little-endian, inside the encrypted transport).
 *
 * From the phone:
 *  - Watch `[13][u16 widest][u8 monitor][u8 view]`, said again every second
 *  - Stop  `[14]`
 *  - Ack   `[15][u8 stream][u32 highest]{[u8 bits]}`: bit n, the lowest of a byte first, is packet `highest - n`
 *
 * From the PC:
 *  - Info   `[83][u8 stream][u8 state][u16 width][u16 height][u16 tile][u8 monitor][u8 monitors]`
 *  - Tile   `[84][u8 stream][u32 seq][u16 tile][u16 version][u8 part][u8 parts]{jpeg}`
 *  - Cursor `[85][u8 stream][u8 visible][u16 x][u16 y]`, in 65536ths
 */
object ScreenCodec {
    const val INFO: Byte = 0x83.toByte()
    const val TILE: Byte = 0x84.toByte()
    const val CURSOR: Byte = 0x85.toByte()

    const val WATCH: Byte = 0x13
    const val STOP: Byte = 0x14
    const val ACK: Byte = 0x15

    /** How many of the latest packets an acknowledgement speaks of. */
    const val ACK_SPAN = 256

    /** Larger pictures than this are refused: nothing sends them, and they would not fit in memory. */
    private const val MAX_SIDE = 16_384
    private const val MAX_PIXELS = 24_000_000L

    fun watch(maxWidth: Int, monitor: Int, view: Int): ByteArray = message(5) {
        put(WATCH).putShort(maxWidth.coerceIn(0, 0xFFFF).toShort()).put(monitor.toByte()).put(view.toByte())
    }

    fun stop(): ByteArray = byteArrayOf(STOP)

    fun ack(stream: Int, highest: Long, arrived: (Long) -> Boolean): ByteArray = message(6 + ACK_SPAN / 8) {
        put(ACK).put(stream.toByte()).putInt(highest.toInt())
        for (byte in 0 until ACK_SPAN / 8) {
            var bits = 0
            for (bit in 0 until 8) if (arrived(highest - (byte * 8 + bit))) bits = bits or (1 shl bit)
            put(bits.toByte())
        }
    }

    private fun message(size: Int, fill: ByteBuffer.() -> Unit): ByteArray =
        ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(fill).array()

    fun parseInfo(buf: ByteArray, len: Int): ScreenInfo? {
        if (len < 11) return null
        val b = reader(buf, len)
        val info = ScreenInfo(
            stream = b.u8(),
            state = ScreenState.values().getOrNull(b.u8()) ?: return null,
            width = b.u16(), height = b.u16(), tile = b.u16(),
            monitor = b.u8(), monitors = b.u8(),
        )
        val sensible = info.width in 1..MAX_SIDE && info.height in 1..MAX_SIDE && info.tile in 16..1024 &&
            info.width.toLong() * info.height <= MAX_PIXELS
        return info.takeIf { sensible || it.state != ScreenState.SHOWING }
    }

    fun parseTile(buf: ByteArray, len: Int): ScreenTile? {
        if (len <= 12) return null
        val b = reader(buf, len)
        val tile = ScreenTile(
            stream = b.u8(),
            seq = b.int.toLong() and 0xFFFF_FFFFL,
            tile = b.u16(), version = b.u16(),
            part = b.u8(), parts = b.u8(),
            data = buf.copyOfRange(12, len),
        )
        return tile.takeIf { it.part < it.parts }
    }

    fun parseCursor(buf: ByteArray, len: Int): ScreenCursor? {
        if (len < 7) return null
        val b = reader(buf, len)
        return ScreenCursor(b.u8(), b.u8() != 0, b.u16() / 65_536f, b.u16() / 65_536f)
    }

    private fun reader(buf: ByteArray, len: Int) = ByteBuffer.wrap(buf, 1, len - 1).order(ByteOrder.LITTLE_ENDIAN)
    private fun ByteBuffer.u8() = get().toInt() and 0xFF
    private fun ByteBuffer.u16() = short.toInt() and 0xFFFF
}

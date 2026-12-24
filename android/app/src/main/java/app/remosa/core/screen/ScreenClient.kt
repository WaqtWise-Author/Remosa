package app.remosa.core.screen

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import kotlin.random.Random

/** The PC's screen as far as it is known: a bitmap that the arriving tiles are drawn into. */
class ScreenPicture(val width: Int, val height: Int, private val tile: Int) {
    val bitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    private val columns = (width + tile - 1) / tile
    val tiles = columns * ((height + tile - 1) / tile)

    private val _drawn = MutableStateFlow(0)

    /** Goes up whenever the bitmap changes. */
    val drawn: StateFlow<Int> = _drawn.asStateFlow()

    /** Puts a tile in its place. One that cannot be read leaves what was there. */
    fun draw(index: Int, jpeg: ByteArray) {
        val decoded = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return
        canvas.drawBitmap(decoded, (index % columns * tile).toFloat(), (index / columns * tile).toFloat(), null)
        decoded.recycle()
        _drawn.value++
    }
}

/** What there is to show of the PC's screen. */
data class ScreenView(
    val watching: Boolean = false,
    /** Null until the PC has answered. */
    val state: ScreenState? = null,
    /** The latest picture. It stays while the screen is [ScreenState.LOCKED]. */
    val picture: ScreenPicture? = null,
    val monitor: Int = 0,
    val monitors: Int = 0,
)

/**
 * Watches the PC's screen.
 *
 * While watching, the PC is asked for it every second, since a phone that falls silent is taken to have stopped. The
 * PC sends the tiles that changed in numbered packets; this puts them together, says which packets arrived (the PC
 * sends the others again), and draws every tile that is whole.
 *
 * [onInfo], [onTile] and [onCursor] are called from the thread that receives packets, which must not be kept waiting:
 * decoding happens on a thread of its own.
 */
class ScreenClient(
    private val scope: CoroutineScope,
    private val timing: Timing = Timing(),
    private val send: (ByteArray) -> Unit,
) {
    data class Timing(
        val watchEveryMs: Long = 1_000,
        /** How often to ask while nothing has come yet. */
        val askAgainMs: Long = 250,
        /** An acknowledgement waits this long for more packets to speak of. */
        val ackAfterMs: Long = 8,
        val ackEvery: Int = 8,
    )

    private val _view = MutableStateFlow(ScreenView())
    val view: StateFlow<ScreenView> = _view.asStateFlow()

    private val _cursor = MutableStateFlow<ScreenCursor?>(null)
    val cursor: StateFlow<ScreenCursor?> = _cursor.asStateFlow()

    /** A tile being put together. */
    private class Assembly(var version: Int = -1, var parts: Array<ByteArray?> = emptyArray(), var missing: Int = 0)

    /** What is known of the stream that is being received. */
    private class Stream(val id: Int, val picture: ScreenPicture) {
        val tiles = arrayOfNulls<Assembly>(picture.tiles)
        var highest = -1L

        /** The packet that was last seen in each place of the span an acknowledgement covers. */
        val seen = LongArray(ScreenCodec.ACK_SPAN) { -1L }
        var unacknowledged = 0
        var ackPlanned = false

        /** Whole tiles that wait to be drawn, only the newest of each. */
        val waiting = LinkedHashMap<Int, ByteArray>()
    }

    private val lock = Any()
    private var stream: Stream? = null
    private var job: Job? = null
    private var maxWidth = 0
    private var monitor = 0

    /** How many places show the picture. From one to the next there is a moment in which both do. */
    private var viewers = 0

    /** Tells the PC one spell of watching from the next, since the phone forgets the picture in between. */
    private var viewing = Random.nextInt(256)
    private var lastAsked = 0L

    private val decoder = Executors.newSingleThreadExecutor { task ->
        Thread(task, "remosa-screen").apply { isDaemon = true }
    }

    /** Starts watching, once for each [stop]. A picture wider than [maxWidth] would be of no use on this phone. */
    fun start(maxWidth: Int) = synchronized(lock) {
        viewers++
        if (job != null) return
        this.maxWidth = maxWidth
        viewing = (viewing + 1) and 0xFF
        stream = null
        _view.value = ScreenView(watching = true)
        job = scope.launch {
            while (true) {
                ask()
                delay(if (_view.value.state == null) timing.askAgainMs else timing.watchEveryMs)
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            val running = job ?: return
            if (--viewers > 0) return
            running.cancel()
            job = null
            stream = null
            _view.value = ScreenView()
            _cursor.value = null
        }
        send(ScreenCodec.stop())
    }

    /** Shows another of the PC's monitors. */
    fun showMonitor(index: Int) {
        synchronized(lock) { monitor = index }
        if (_view.value.watching) ask()
    }

    /**
     * The connection is a new one. The PC may be running a new process, which numbers its streams from the start, so
     * nothing it sends may be taken for a part of what came before. The picture stays until there is another.
     */
    fun reconnected() {
        synchronized(lock) {
            if (job == null) return
            viewing = (viewing + 1) and 0xFF
            stream = null
        }
        ask()
    }

    private fun ask() {
        val message = synchronized(lock) {
            lastAsked = System.nanoTime()
            ScreenCodec.watch(maxWidth, monitor, viewing)
        }
        send(message)
    }

    fun onInfo(info: ScreenInfo): Unit = synchronized(lock) {
        if (job == null) return
        if (info.state == ScreenState.SHOWING && stream?.id != info.stream) {
            stream = Stream(info.stream, ScreenPicture(info.width, info.height, info.tile))
            _cursor.value = null
        }
        _view.value = ScreenView(true, info.state, stream?.picture ?: _view.value.picture, info.monitor, info.monitors)
    }

    fun onCursor(cursor: ScreenCursor): Unit = synchronized(lock) {
        if (stream?.id == cursor.stream) _cursor.value = cursor
    }

    fun onTile(packet: ScreenTile) {
        val acknowledgement = synchronized(lock) {
            val current = stream
            if (job == null) return
            if (current == null || current.id != packet.stream) {
                // What this belongs to was said in a message that got lost: ask, and it is said again.
                if (System.nanoTime() - lastAsked < STRANGER_PAUSE_NS) return
                null
            } else {
                assemble(current, packet)
                acknowledge(current, packet.seq) ?: return
            }
        }
        if (acknowledgement == null) ask() else send(acknowledgement)
    }

    private fun assemble(stream: Stream, packet: ScreenTile) {
        if (packet.tile >= stream.tiles.size) return
        val tile = stream.tiles[packet.tile] ?: Assembly().also { stream.tiles[packet.tile] = it }
        if (tile.version != packet.version) {
            // Versions start over at 65536; a late packet of an older one is only acknowledged.
            if (tile.version >= 0 && (packet.version - tile.version).toShort() < 0) return
            tile.version = packet.version
            tile.parts = arrayOfNulls(packet.parts)
            tile.missing = packet.parts
        }
        if (packet.part >= tile.parts.size || tile.missing == 0 || tile.parts[packet.part] != null) return
        tile.parts[packet.part] = packet.data
        if (--tile.missing > 0) return

        val jpeg = ByteArray(tile.parts.sumOf { it!!.size })
        var at = 0
        for (part in tile.parts) {
            part!!.copyInto(jpeg, at)
            at += part.size
        }
        tile.parts = emptyArray()
        // One draw at a time: the one that is under way takes this along.
        if (stream.waiting.isEmpty()) decoder.execute { draw(stream) }
        stream.waiting[packet.tile] = jpeg
    }

    private fun draw(from: Stream) {
        while (true) {
            val (index, jpeg) = synchronized(lock) {
                if (stream !== from) return
                from.waiting.entries.firstOrNull()?.toPair() ?: return
            }
            try {
                from.picture.draw(index, jpeg)
            } catch (t: Throwable) {
                // A tile that cannot be drawn is no reason for the app to end.
                Log.w(TAG, "a tile could not be drawn: ${t.javaClass.simpleName}")
            }
            // Only now, so that `assemble` does not start a second one meanwhile; unless there is a newer one.
            synchronized(lock) { if (from.waiting[index] === jpeg) from.waiting.remove(index) }
        }
    }

    /** Notes that a packet arrived. Returns what to tell the PC, if it is time to. */
    private fun acknowledge(stream: Stream, seq: Long): ByteArray? {
        stream.seen[(seq % ScreenCodec.ACK_SPAN).toInt()] = seq
        stream.highest = maxOf(stream.highest, seq)
        stream.unacknowledged++
        if (stream.unacknowledged >= timing.ackEvery) return acknowledgement(stream)
        if (!stream.ackPlanned) {
            stream.ackPlanned = true
            scope.launch {
                delay(timing.ackAfterMs)
                val message = synchronized(lock) {
                    stream.ackPlanned = false
                    if (stream.unacknowledged > 0 && this@ScreenClient.stream === stream) acknowledgement(stream) else null
                }
                message?.let(send)
            }
        }
        return null
    }

    private fun acknowledgement(stream: Stream): ByteArray {
        stream.unacknowledged = 0
        return ScreenCodec.ack(stream.id, stream.highest) { seq ->
            seq >= 0 && stream.seen[(seq % ScreenCodec.ACK_SPAN).toInt()] == seq
        }
    }

    fun shutdown() {
        stop()
        decoder.shutdownNow()
    }

    private companion object {
        const val TAG = "ScreenClient"
        const val STRANGER_PAUSE_NS = 150_000_000L
    }
}

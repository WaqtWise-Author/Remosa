package app.remosa.core.screen

import kotlin.math.abs
import kotlin.math.hypot

/** What fingers on the PC's picture ask for. Every place is in pixels of the phone's screen. */
interface ScreenTouches {
    /** Whether one finger moves the picture (there is more of it than can be seen) or the pointer. */
    val canPan: Boolean

    fun click(at: Point, right: Boolean)
    fun point(at: Point)

    /** The left button goes down, and up again at [release]. */
    fun press(at: Point)
    fun release(at: Point)

    /** Wheel notches; positive scrolls up. */
    fun scroll(notches: Int, at: Point)
    fun pan(dx: Float, dy: Float)
    fun zoom(factor: Float, at: Point)

    /** A finger has rested long enough for a right click or a drag. */
    fun held()
}

/**
 * Turns fingers on the picture into what a mouse would do there:
 *
 *  - **Tap**: a click where the finger is. Two quick taps are a double-click.
 *  - **Press and hold**, then let go: a right click. Hold and then move: drag, as with the left button down.
 *  - **One finger, move**: moves the picture if there is more to see, or else the pointer.
 *  - **Two fingers**: pinch to zoom, slide to scroll, tap for a right click.
 *
 * Like [app.remosa.core.input.GestureEngine] it knows nothing of Android, and time comes in from outside.
 * [update] takes where all the fingers are, whenever that changes; [tick] has to be called while a finger rests.
 */
class ScreenGestures(private val out: ScreenTouches) {

    /** A finger may move this far, in pixels, and still count as resting. */
    var slop = 24f

    /** How far two fingers slide for one wheel notch. */
    var notch = 60f
    var naturalScrolling = true

    private enum class Mode { NONE, ONE, HELD, MOVING, DRAGGING, TWO, SCROLLING, ZOOMING, SPENT }

    private var mode = Mode.NONE
    private var start = Point(0f, 0f)
    private var last = Point(0f, 0f)
    private var startMs = 0L
    private var spread = 0f
    private var startSpread = 0f
    private var scrolled = 0f

    private var tapped: Point? = null
    private var tappedMs = 0L

    /** Whether [tick] is needed. */
    val waiting: Boolean get() = mode == Mode.ONE

    fun update(fingers: List<Point>, timeMs: Long) {
        tick(timeMs)
        when {
            fingers.isEmpty() -> lifted(timeMs)
            mode == Mode.SPENT -> Unit
            fingers.size == 1 -> one(fingers[0], timeMs)
            fingers.size == 2 -> two(fingers, timeMs)
            else -> spend()
        }
    }

    fun tick(timeMs: Long) {
        if (mode == Mode.ONE && timeMs - startMs >= HOLD_MS) {
            mode = Mode.HELD
            out.held()
        }
    }

    /** The system took the fingers away. Nothing may stay pressed. */
    fun cancel() {
        spend()
        mode = Mode.NONE
    }

    private fun spend() {
        if (mode == Mode.DRAGGING) out.release(last)
        mode = Mode.SPENT
    }

    private fun lifted(timeMs: Long) {
        when (mode) {
            Mode.ONE -> tap(timeMs)
            Mode.HELD -> out.click(start, right = true)
            Mode.DRAGGING -> out.release(last)
            Mode.TWO -> if (timeMs - startMs < TWO_TAP_MS) out.click(start, right = true)
            else -> Unit
        }
        mode = Mode.NONE
    }

    private fun tap(timeMs: Long) {
        // Windows only takes two clicks for a double-click if they are at the same place, which no finger manages.
        val before = tapped?.takeIf { timeMs - tappedMs <= DOUBLE_TAP_MS && away(it, start) <= slop * 2 }
        val at = before ?: start
        out.click(at, right = false)
        tapped = if (before == null) at else null
        tappedMs = timeMs
    }

    private fun one(finger: Point, timeMs: Long) {
        when (mode) {
            Mode.NONE -> {
                mode = Mode.ONE
                start = finger
                startMs = timeMs
            }
            Mode.ONE -> if (away(start, finger) > slop) {
                mode = Mode.MOVING
                move(finger)
            } else {
                return
            }
            Mode.HELD -> if (away(start, finger) > slop / 2) {
                mode = Mode.DRAGGING
                out.press(start)
                out.point(finger)
            } else {
                return
            }
            Mode.MOVING -> move(finger)
            Mode.DRAGGING -> out.point(finger)
            // One of two was lifted: what is left of the gesture means nothing. A tap ends a little unevenly, though.
            Mode.TWO -> return
            else -> return spend()
        }
        last = finger
    }

    private fun move(to: Point) {
        if (out.canPan) out.pan(to.x - last.x, to.y - last.y) else out.point(to)
    }

    private fun two(fingers: List<Point>, timeMs: Long) {
        val (a, b) = fingers
        val middle = Point((a.x + b.x) / 2, (a.y + b.y) / 2)
        val now = away(a, b).coerceAtLeast(1f)
        when (mode) {
            Mode.NONE, Mode.ONE, Mode.MOVING -> {
                mode = Mode.TWO
                start = middle
                startMs = timeMs
                startSpread = now
                scrolled = 0f
            }
            Mode.TWO -> {
                if (abs(now - startSpread) > slop * 1.5f) {
                    mode = Mode.ZOOMING
                } else if (away(start, middle) > slop) {
                    mode = Mode.SCROLLING
                    // What is under the fingers scrolls, not whatever is under the pointer.
                    out.point(start)
                    scroll(middle.y - start.y, middle)
                }
            }
            Mode.SCROLLING -> scroll(middle.y - last.y, middle)
            Mode.ZOOMING -> {
                out.zoom(now / spread, middle)
                out.pan(middle.x - last.x, middle.y - last.y)
            }
            else -> return spend()
        }
        spread = now
        last = middle
    }

    private fun scroll(dy: Float, at: Point) {
        scrolled += dy
        val notches = (scrolled / notch).toInt()
        if (notches == 0) return
        scrolled -= notches * notch
        out.scroll(if (naturalScrolling) notches else -notches, at)
    }

    private fun away(a: Point, b: Point) = hypot(a.x - b.x, a.y - b.y)

    companion object {
        const val HOLD_MS = 450L
        const val DOUBLE_TAP_MS = 350L
        const val TWO_TAP_MS = 300L
    }
}

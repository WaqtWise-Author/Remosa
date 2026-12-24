package app.remosa.core.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fingers on the picture, on a scripted timeline: nothing here sleeps. */
class ScreenGesturesTest {

    private class Rig(override var canPan: Boolean = false) : ScreenTouches {
        val did = mutableListOf<String>()
        val gestures = ScreenGestures(this).also { it.slop = 10f; it.notch = 50f }
        var now = 5_000L

        private fun at(p: Point) = "${p.x.toInt()},${p.y.toInt()}"
        override fun click(at: Point, right: Boolean) { did += "${if (right) "right" else "left"} ${at(at)}" }
        override fun point(at: Point) { did += "point ${at(at)}" }
        override fun press(at: Point) { did += "press ${at(at)}" }
        override fun release(at: Point) { did += "release ${at(at)}" }
        override fun scroll(notches: Int, at: Point) { did += "scroll $notches" }
        override fun pan(dx: Float, dy: Float) { if (dx != 0f || dy != 0f) did += "pan ${dx.toInt()},${dy.toInt()}" }
        override fun zoom(factor: Float, at: Point) { did += "zoom %.1f".format(java.util.Locale.ROOT, factor) }
        override fun held() { did += "held" }

        fun fingers(vararg xy: Int, after: Long = 16) {
            now += after
            gestures.update(xy.toList().chunked(2) { Point(it[0].toFloat(), it[1].toFloat()) }, now)
        }

        fun rest(ms: Long) {
            now += ms
            gestures.tick(now)
        }

        fun tap(x: Int, y: Int) {
            fingers(x, y)
            fingers(after = 60)
        }
    }

    private fun expect(rig: Rig, vararg what: String) = assertEquals(what.toList(), rig.did)

    @Test
    fun `a tap clicks where the finger is`() = Rig().run {
        tap(100, 200)
        expect(this, "left 100,200")
    }

    @Test
    fun `a finger that trembles still taps, and where it came down`() = Rig().run {
        fingers(100, 200); fingers(105, 203); fingers()
        expect(this, "left 100,200")
    }

    @Test
    fun `two quick taps click twice at the same place`() = Rig().run {
        tap(100, 200); tap(108, 195)
        expect(this, "left 100,200", "left 100,200")
    }

    @Test
    fun `taps that are far apart, or slow, are clicks of their own`() = Rig().run {
        tap(100, 200); tap(300, 200)
        rest(1_000)
        tap(305, 200)
        expect(this, "left 100,200", "left 300,200", "left 305,200")
    }

    @Test
    fun `press and hold is a right click, once the finger is lifted`() = Rig().run {
        fingers(100, 200); rest(500)
        expect(this, "held")
        fingers()
        expect(this, "held", "right 100,200")
    }

    @Test
    fun `hold and then move drags`() = Rig().run {
        fingers(100, 200); rest(500); fingers(130, 200); fingers(160, 220); fingers()
        expect(this, "held", "press 100,200", "point 130,200", "point 160,220", "release 160,220")
    }

    @Test
    fun `nothing stays pressed when the system takes the fingers, or another one comes`() {
        for (end in listOf<Rig.() -> Unit>({ gestures.cancel() }, { fingers(130, 200, 10, 10) })) {
            val rig = Rig()
            with(rig) { fingers(100, 200); rest(500); fingers(130, 200); end() }
            assertEquals("release 130,200", rig.did.last())
            with(rig) { fingers(); }
            assertEquals(1, rig.did.count { it.startsWith("release") })
        }
    }

    @Test
    fun `one finger moves the pointer over a picture that is all there`() = Rig().run {
        fingers(100, 200); fingers(130, 200); fingers(150, 210); fingers()
        expect(this, "point 130,200", "point 150,210")
    }

    @Test
    fun `one finger moves a picture that is larger than the phone`() = Rig(canPan = true).run {
        fingers(100, 200); fingers(130, 200); fingers(150, 210); fingers()
        expect(this, "pan 30,0", "pan 20,10")
    }

    @Test
    fun `two fingers scroll what is under them`() = Rig().run {
        fingers(100, 200, 200, 200)
        fingers(100, 220, 200, 220)
        fingers(100, 260, 200, 260)
        fingers(100, 310, 200, 310)
        fingers()
        expect(this, "point 150,200", "scroll 1", "scroll 1")
    }

    @Test
    fun `scrolling follows the setting for its direction`() = Rig().run {
        gestures.naturalScrolling = false
        fingers(100, 200, 200, 200); fingers(100, 310, 200, 310)
        expect(this, "point 150,200", "scroll -2")
    }

    @Test
    fun `two fingers that part zoom, and do not scroll`() = Rig().run {
        fingers(100, 200, 200, 200)
        fingers(90, 200, 210, 200)
        fingers(50, 200, 250, 200)
        fingers(0, 200, 300, 200)
        fingers()
        // From where it is clear what they do, so that the picture does not jump.
        expect(this, "zoom 1.7", "zoom 1.5")
    }

    @Test
    fun `a tap with two fingers is a right click, also when they lift one by one`() = Rig().run {
        fingers(100, 200); fingers(100, 200, 200, 200); fingers(200, 200); fingers()
        expect(this, "right 150,200")
    }

    @Test
    fun `a finger that is left over after scrolling does nothing`() = Rig().run {
        fingers(100, 200, 200, 200); fingers(100, 230, 200, 230)
        did.clear()
        fingers(100, 230); fingers(300, 400); rest(800); fingers()
        assertTrue(did.toString(), did.isEmpty())
        tap(10, 10)
        expect(this, "left 10,10")
    }
}

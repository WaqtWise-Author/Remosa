package app.remosa.core.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewportTest {

    /** A 1920×1080 picture on a phone that is 2000×900: as high as it goes, with room at both sides. */
    private val whole = Viewport(2000f, 900f, 1920f, 1080f).settled()

    private fun near(expected: Point, actual: Point?) {
        assertEquals(expected.x, actual!!.x, 0.002f)
        assertEquals(expected.y, actual.y, 0.002f)
    }

    @Test
    fun `the whole picture fits, in the middle`() {
        assertEquals(1600f, whole.width, 0.1f)
        assertEquals(200f, whole.left, 0.1f)
        assertEquals(0f, whole.top, 0.1f)
        assertFalse(whole.canPan)
    }

    @Test
    fun `a finger's place is found on the picture, and beside it there is nothing`() {
        near(Point(0.5f, 0.5f), whole.toPicture(1000f, 450f))
        near(Point(0f, 0f), whole.toPicture(200f, 0f))
        assertNull(whole.toPicture(100f, 450f))
        near(Point(0f, 0.5f), whole.nearest(100f, 450f))
    }

    @Test
    fun `zooming keeps what is under the fingers under them`() {
        val before = whole.toPicture(700f, 300f)!!
        val zoomed = whole.zoomBy(3f, 700f, 300f)
        near(before, zoomed.toPicture(700f, 300f))
        assertTrue(zoomed.canPan)
    }

    @Test
    fun `zoom has an end in both directions`() {
        assertEquals(Viewport.MAX_ZOOM, whole.zoomBy(100f, 0f, 0f).zoom, 0f)
        assertEquals(whole, whole.zoomBy(2f, 900f, 300f).zoomBy(0.01f, 900f, 300f))
    }

    @Test
    fun `a zoomed picture is never moved away from the edge`() {
        val zoomed = whole.zoomBy(2f, 1000f, 450f)
        assertEquals(0f, zoomed.pan(5000f, 5000f).left, 0.1f)
        val end = zoomed.pan(-5000f, -5000f)
        assertEquals(2000f, end.left + end.width, 0.1f)
        assertEquals(900f, end.top + end.height, 0.1f)
    }

    @Test
    fun `with the keyboard up the picture keeps its size, and what was touched can be seen`() {
        val covered = whole.copy(covered = 500f).settled()
        assertEquals(whole.width, covered.width, 0.1f)
        assertTrue(covered.canPan)
        val shown = covered.reveal(Point(0.5f, 0.9f))
        assertTrue(shown.toPhone(Point(0.5f, 0.9f)).y in 0f..400f)
        // Something that is in view already stays where it is.
        assertEquals(covered.top, covered.reveal(Point(0.5f, 0.3f)).top, 0.1f)
    }
}

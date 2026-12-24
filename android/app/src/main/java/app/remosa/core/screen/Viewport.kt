package app.remosa.core.screen

/** A point, in pixels of the phone's screen or as a fraction of the picture, whichever is said. */
data class Point(val x: Float, val y: Float)

/**
 * Which part of the PC's picture the phone shows, and where. The picture fits the [area][areaWidth] at a [zoom] of 1.
 * The lowest part of the area may be [covered] by the phone's keyboard; the picture keeps its size then, and can be
 * moved up to see what is behind.
 */
data class Viewport(
    val areaWidth: Float,
    val areaHeight: Float,
    val pictureWidth: Float,
    val pictureHeight: Float,
    val covered: Float = 0f,
    val zoom: Float = 1f,
    val left: Float = 0f,
    val top: Float = 0f,
) {
    private val fit: Float = minOf(areaWidth / pictureWidth, areaHeight / pictureHeight)

    /** Phone pixels for one pixel of the picture. */
    val scale: Float get() = fit * zoom
    val width: Float get() = pictureWidth * scale
    val height: Float get() = pictureHeight * scale
    private val visibleHeight: Float get() = (areaHeight - covered).coerceAtLeast(1f)

    /** Whether there is more of the picture than can be seen. */
    val canPan: Boolean get() = width > areaWidth + 1 || height > visibleHeight + 1

    /** In its place: in the middle if there is room around it, and without a gap at an edge if there is not. */
    fun settled(): Viewport = copy(left = place(left, width, areaWidth), top = place(top, height, visibleHeight))

    private fun place(at: Float, size: Float, room: Float) =
        if (size <= room) (room - size) / 2 else at.coerceIn(room - size, 0f)

    fun pan(dx: Float, dy: Float): Viewport = copy(left = left + dx, top = top + dy).settled()

    /** Zooms by [factor], keeping what is under [x], [y] where it is. */
    fun zoomBy(factor: Float, x: Float, y: Float): Viewport {
        val next = (zoom * factor).coerceIn(1f, MAX_ZOOM)
        val ratio = next / zoom
        return copy(zoom = next, left = x - (x - left) * ratio, top = y - (y - top) * ratio).settled()
    }

    /** The point of the picture under a point of the phone, as a fraction, or null beside the picture. */
    fun toPicture(x: Float, y: Float): Point? {
        val point = Point((x - left) / width, (y - top) / height)
        return point.takeIf { it.x in 0f..1f && it.y in 0f..1f }
    }

    /** [toPicture] for a finger that may slide off the edge: the nearest point there is. */
    fun nearest(x: Float, y: Float) =
        Point(((x - left) / width).coerceIn(0f, 1f), ((y - top) / height).coerceIn(0f, 1f))

    fun toPhone(point: Point) = Point(left + point.x * width, top + point.y * height)

    /** Moved no further than it takes for a point of the picture to be seen. */
    fun reveal(point: Point): Viewport {
        val at = toPhone(point)
        fun shift(at: Float, room: Float): Float {
            val margin = room * EDGE
            return when {
                at < margin -> margin - at
                at > room - margin -> room - margin - at
                else -> 0f
            }
        }
        return pan(shift(at.x, areaWidth), shift(at.y, visibleHeight))
    }

    companion object {
        const val MAX_ZOOM = 6f
        private const val EDGE = 0.2f
    }
}

package dittotrace.drawing.files

import dittotrace.geometry.Point
import dittotrace.geometry.PointList
import dittotrace.geometry.Polygon
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.RealPoint
import dittotrace.geometry.contains
import dittotrace.maths.rounded
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** A picture as it is before it is traced: how light each dot is, from 0 for black to 255 for white, row by row from the top. */
class GreyPicture(val width: Int, val height: Int, val dots: ByteArray) {
    init {
        require(width > 0 && height > 0 && dots.size == width * height) { "The picture has ${dots.size} dots for $width by $height" }
    }

    /** How light a dot is. All around the picture is white. */
    internal fun at(x: Int, y: Int): Int = if (x in 0 until width && y in 0 until height) dots[y * width + x].toInt() and WHITE else WHITE

    companion object {
        const val WHITE = 255

        /** The picture whose dots are [argb], as the eye sees how light their colours are. What is see-through is white. */
        fun ofColors(width: Int, height: Int, argb: IntArray): GreyPicture = GreyPicture(
            width,
            height,
            ByteArray(argb.size) { i ->
                val color = argb[i]
                fun part(shift: Int) = (color ushr shift) and WHITE
                val alpha = part(ALPHA)
                val light = (part(RED) * RED_SHARE + part(GREEN) * GREEN_SHARE + part(0) * BLUE_SHARE) / ALL
                (WHITE + (light - WHITE) * alpha / WHITE).toByte()
            },
        )

        private const val ALPHA = 24
        private const val RED = 16
        private const val GREEN = 8
        private const val RED_SHARE = 299
        private const val GREEN_SHARE = 587
        private const val BLUE_SHARE = 114
        private const val ALL = 1000
    }
}

/** How a picture is traced. */
data class PictureUse(
    /** How large a dot is on the design. */
    val dotSize: Double,

    /** What is darker than this, from 0 to 255, becomes a shape. */
    val threshold: Int = 128,

    /** Whether what is light becomes a shape, and not what is dark. The room around the picture never does. */
    val isInverted: Boolean = false,

    /** How far lines may be from the edges in the picture, in dots. More of it makes them smoother. */
    val smoothing: Double = 0.4,

    /** Specks and holes of a smaller area, in dots, are left out. */
    val leastArea: Double = 4.0,
)

/** The filled shapes that [picture] shows, with its middle at the origin. */
fun tracePicture(picture: GreyPicture, use: PictureUse, layer: String = ""): ReadDrawing {
    val outlines = PictureTracer(picture, use).outlines()
    val maker = ShapeMaker(DrawingUse(isOutline = false))
    maker.areas(nested(outlines), layer)
    return maker.drawing()
}

/** The outlines, which go round one way, with those in them that go the other way as their holes. */
private fun nested(outlines: List<Polyline>): PolygonSet {
    val (outer, holes) = outlines.partition { it.signedArea > 0 }
    val polygons = outer.sortedBy { it.signedArea }.map { Polygon(it) }
    for (hole in holes) {
        val p = hole.points[0]
        polygons.find { p in it.outline.box && it.outline.contains(p) }?.contours?.add(hole)
    }
    return PolygonSet(polygons.toMutableList())
}

/**
 * Finds the lines where a picture is as light as the threshold. They run between the middles of dots, at the place where the light would
 * be just that if it changed evenly, so that soft edges come out as smooth as they look.
 */
private class PictureTracer(private val picture: GreyPicture, private val use: PictureUse) {
    /** The places between dots, with one more dot on each side. Each has a side to the right and one down. */
    private val across = picture.width + 2
    private val down = picture.height + 2

    /** For each side that a line crosses the one that it crosses next. */
    private val next = IntArray(2 * across * down) { NONE }

    /** How much a dot is within what becomes a shape: above zero where it is. */
    private fun depth(x: Int, y: Int): Double {
        val isAround = x == 0 || y == 0 || x == across - 1 || y == down - 1
        val light = picture.at(x - 1, y - 1)
        return when {
            isAround -> -OUTSIDE
            use.isInverted -> light - use.threshold + HALF
            else -> use.threshold - light - HALF
        }
    }

    fun outlines(): List<Polyline> {
        for (y in 0 until down - 1) for (x in 0 until across - 1) link(x, y)
        val outlines = ArrayList<Polyline>()
        for (start in next.indices) {
            if (next[start] == NONE) continue
            val points = ArrayList<RealPoint>()
            var side = start
            while (next[side] != NONE) {
                points += crossing(side)
                side = next[side].also { next[side] = NONE }
            }
            outline(points)?.let(outlines::add)
        }
        return outlines
    }

    /** Says where the lines go that cross the square whose first corner is the dot at [x] and [y]. */
    private fun link(x: Int, y: Int) {
        val depths = doubleArrayOf(depth(x, y), depth(x + 1, y), depth(x + 1, y + 1), depth(x, y + 1))
        val first = depths.indices.firstOrNull { depths[it] <= 0 && depths[(it + 1) % CORNERS] > 0 } ?: return
        val isJoined = depths.sum() > 0
        val entries = ArrayList<Int>(2)
        val exits = ArrayList<Int>(2)
        for (i in 0 until CORNERS) {
            val corner = (first + i) % CORNERS
            val (from, to) = depths[corner] to depths[(corner + 1) % CORNERS]
            if (from <= 0 && to > 0) entries += side(x, y, corner)
            if (from > 0 && to <= 0) exits += side(x, y, corner)
        }
        // Where two corners across from each other are inside, the middle says whether they hang together.
        for (i in exits.indices) next[exits[i]] = entries[if (isJoined) (i + 1) % entries.size else i]
    }

    private fun side(x: Int, y: Int, corner: Int): Int = when (corner) {
        0 -> 2 * (y * across + x)
        1 -> 2 * (y * across + x + 1) + 1
        2 -> 2 * ((y + 1) * across + x)
        else -> 2 * (y * across + x) + 1
    }

    private fun crossing(side: Int): RealPoint {
        val (x, y) = side / 2 % across to side / 2 / across
        val isDown = side % 2 == 1
        val from = depth(x, y)
        val to = if (isDown) depth(x, y + 1) else depth(x + 1, y)
        val share = from / (from - to)
        return if (isDown) RealPoint(x.toDouble(), y + share) else RealPoint(x + share, y.toDouble())
    }

    private fun outline(points: List<RealPoint>): Polyline? {
        val area = points.indices.sumOf { points[it].cross(points[(it + 1) % points.size]) } / 2
        if (abs(area) < use.leastArea) return null
        val middle = RealPoint((across - 1) / 2.0, (down - 1) / 2.0)
        val kept = smoothed(points)
        if (kept.size <= 2) return null
        return Polyline(
            PointList.of(kept.map { p -> ((p - middle) * use.dotSize).let { Point(it.x.rounded(), it.y.rounded()) } }),
            closed = true,
        )
    }

    /** The corners of a ring where lines meet that all of its points are near to. */
    private fun smoothed(ring: List<RealPoint>): List<RealPoint> {
        val isKept = BooleanArray(ring.size)
        val far = ring.indices.maxBy { (ring[it] - ring[0]).squaredLength }
        val spans = ArrayDeque(listOf(0 to far, far to ring.size))
        while (spans.isNotEmpty()) {
            val (from, to) = spans.removeLast()
            isKept[from] = true
            val (a, b) = ring[from] to ring[to % ring.size]
            val worst = (from + 1 until to).maxByOrNull { distance(ring[it], a, b) } ?: continue
            if (distance(ring[worst], a, b) > use.smoothing) {
                spans += from to worst
                spans += worst to to
            }
        }
        val corners = ring.indices.filter { isKept[it] }
        if (corners.size <= 2) return emptyList()
        val lines = corners.indices.map { i ->
            val to = if (i == corners.lastIndex) ring.size + corners[0] else corners[i + 1]
            fitted((corners[i]..to).map { ring[it % ring.size] })
        }
        return corners.indices.map { i -> meeting(lines[(i + lines.size - 1) % lines.size], lines[i], ring[corners[i]]) }
    }

    /** The line that is nearest to [points] on the whole, as a point on it and its way. */
    private fun fitted(points: List<RealPoint>): Pair<RealPoint, RealPoint> {
        // The ends are where the lines beside this one start, so they say less than the others.
        val own = if (points.size > MOST_FOR_ENDS) points.subList(1, points.size - 1) else points
        val middle = own.fold(RealPoint.ZERO, RealPoint::plus) / own.size.toDouble()
        var (xx, xy) = 0.0 to 0.0
        var yy = 0.0
        for (p in own) {
            val way = p - middle
            xx += way.x * way.x
            xy += way.x * way.y
            yy += way.y * way.y
        }
        val angle = atan2(2 * xy, xx - yy) / 2
        return middle to RealPoint(cos(angle), sin(angle))
    }

    /** Where two lines meet, if that is near [corner]. */
    private fun meeting(a: Pair<RealPoint, RealPoint>, b: Pair<RealPoint, RealPoint>, corner: RealPoint): RealPoint {
        val turn = a.second.cross(b.second)
        if (abs(turn) < LEAST_TURN) return corner
        val at = a.first + a.second * ((b.first - a.first).cross(b.second) / turn)
        return if ((at - corner).length <= use.smoothing + 1) at else corner
    }

    private fun distance(p: RealPoint, a: RealPoint, b: RealPoint): Double {
        val way = b - a
        val share = if (way.squaredLength == 0.0) 0.0 else ((p - a).dot(way) / way.squaredLength).coerceIn(0.0, 1.0)
        return (a + way * share - p).length
    }

    private companion object {
        const val NONE = -1
        const val CORNERS = 4
        const val HALF = 0.5
        const val MOST_FOR_ENDS = 4
        const val LEAST_TURN = 0.05
        const val OUTSIDE = 127.5
    }
}

package dittotrace.geometry

import dittotrace.maths.acos
import dittotrace.maths.atan2
import dittotrace.maths.cos
import dittotrace.maths.rounded
import dittotrace.maths.sin
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/** How the corners of an offset polygon are made: extended to a point, cut straight across, or rounded. */
internal enum class JoinType { MITER, SQUARE, ROUND }

/**
 * Moves the sides of polygons out by [distance], or in where it is below zero. The rings that come out cross themselves
 * and each other where sides meet; the part they wind around once or more is the result.
 *
 * Outlines go in with an area above zero and holes with one below it.
 */
internal class PolygonOffset(
    private val distance: Double,
    private val join: JoinType,
    private val miterLimit: Double,
    private val arcTolerance: Double,
) {
    val rings = mutableListOf<PointList>()
    private var normalX = DoubleArray(0)
    private var normalY = DoubleArray(0)
    private var out = PointList()
    private var stepsPerRadian = 0.0
    private var stepSin = 0.0
    private var stepCos = 0.0

    /** Below this, one more than the cosine of the turn, a corner is too sharp to be extended to a point. */
    private val sharpest = if (miterLimit <= 1) 2.0 else 2.0 / (miterLimit * miterLimit)

    init {
        if (join == JoinType.ROUND) setArcSteps()
    }

    /**
     * Whether an inside corner can go straight to where the two moved sides cross. That is so while growing, since both
     * strips along the sides cover the loop that is made otherwise; a round corner needs more than a step for it.
     */
    private val takesInnerCrossings = join == JoinType.ROUND && distance > 0 && stepsPerRadian * PI >= 2

    private fun setArcSteps() {
        val radius = abs(distance)
        val tolerance = if (arcTolerance > ALMOST_ZERO) minOf(radius, arcTolerance) else radius * DEFAULT_TOLERANCE
        val stepsPerTurn = minOf(PI / acos(1 - tolerance / radius), radius * PI)
        stepSin = sin(2 * PI / stepsPerTurn)
        stepCos = cos(2 * PI / stepsPerTurn)
        if (distance < 0) stepSin = -stepSin
        stepsPerRadian = stepsPerTurn / (2 * PI)
    }

    /** Offsets a closed ring. */
    fun addRing(ring: PointList) {
        val path = withoutRepeats(ring)
        while (path.size > 1 && path.last() == path.first()) path.removeLast()
        if (path.isEmpty()) return
        if (path.size == 1) {
            if (distance >= 1) growPoint(path[0])
            return
        }
        // A path without area can only grow.
        if (distance < 0 && isFlat(path)) return
        setNormals(path)
        out = PointList(path.size * 2)
        if (path.size <= 2) {
            for (j in path.indices) turnCorner(path, j, if (j == 0) path.lastIndex else j - 1)
        } else {
            turnCorners(path)
        }
        rings.add(out)
    }

    /** Makes a strip of twice the distance along a line, cut off square at its ends. */
    fun addLine(line: PointList) {
        val path = withoutRepeats(line)
        if (path.isEmpty()) return
        if (path.size == 1) {
            growPoint(path[0])
            return
        }
        setNormals(path)
        out = PointList(path.size * LINE_ROOM)
        val last = path.lastIndex
        capEnd(path, 0)
        for (j in 1 until last) turnCorner(path, j, j - 1, isLine = true)
        for (i in last downTo 1) {
            normalX[i] = -normalX[i - 1]
            normalY[i] = -normalY[i - 1]
        }
        normalX[0] = normalX[last]
        normalY[0] = normalY[last]
        capEnd(path, last)
        for (j in last - 1 downTo 1) turnCorner(path, j, j + 1, isLine = true)
        rings.add(out)
    }

    private fun withoutRepeats(points: PointList): PointList {
        val path = PointList(points.size)
        points.forEach { if (path.isEmpty() || path.last() != it) path.add(it) }
        return path
    }

    private fun isFlat(path: PointList): Boolean {
        for (i in 2 until path.size) if (orientation(path[0], path[1], path[i]) != 0) return false
        return true
    }

    private fun growPoint(p: Point) {
        val radius = abs(distance)
        val ring = PointList()
        if (join == JoinType.ROUND) {
            val asked = ceil(stepsPerRadian * 2 * PI).toInt()
            val steps = if (asked > 2) asked else (PI * sqrt(radius)).toInt()
            val stepX = cos(2 * PI / steps)
            val stepY = sin(2 * PI / steps)
            ring.add(placed(p.x + radius, p.y.toDouble()))
            var dx = stepX
            var dy = stepY
            for (i in 1 until steps) {
                ring.add(placed(p.x + radius * dx, p.y + radius * dy))
                val turned = dx * stepX - dy * stepY
                dy = dy * stepX + dx * stepY
                dx = turned
            }
        } else {
            val d = ceil(radius)
            ring.add(placed(p.x - d, p.y - d))
            ring.add(placed(p.x + d, p.y - d))
            ring.add(placed(p.x + d, p.y + d))
            ring.add(placed(p.x - d, p.y + d))
        }
        rings.add(ring)
    }

    private fun placed(x: Double, y: Double) = Point(x.rounded(), y.rounded())

    private fun add(x: Double, y: Double) = out.add(placed(x, y))

    private fun setNormals(path: PointList) {
        if (normalX.size < path.size) {
            normalX = DoubleArray(path.size)
            normalY = DoubleArray(path.size)
        }
        for (i in path.indices) {
            val a = path[i]
            val b = path[if (i == path.lastIndex) 0 else i + 1]
            val dx = b.x.toDouble() - a.x
            val dy = b.y.toDouble() - a.y
            val inverse = if (a == b) 0.0 else 1.0 / sqrt(dx * dx + dy * dy)
            normalX[i] = dy * inverse
            normalY[i] = -(dx * inverse)
        }
    }

    private fun turnSin(j: Int, k: Int) = normalY[j] * normalX[k] - normalY[k] * normalX[j]
    private fun turnCos(j: Int, k: Int) = normalX[j] * normalX[k] + normalY[j] * normalY[k]

    private fun turnCorners(path: PointList) {
        val last = path.lastIndex
        fun after(j: Int) = if (j == last) 0 else j + 1
        val firstReach = reach(path, 0, last)
        var reachBefore = reach(path, last, last - 1)
        var reachHere = firstReach
        var k = last
        for (j in path.indices) {
            val reachAfter = if (j == last) firstReach else reach(path, j + 1, j)
            val fits = reachHere > 0 && reachBefore + reachHere <= length(path[k], path[j]) &&
                reachHere + reachAfter <= length(path[j], path[after(j)])
            if (fits) miter(path, j, k, turnCos(j, k)) else turnCorner(path, j, k)
            reachBefore = reachHere
            reachHere = reachAfter
            k = j
        }
    }

    private fun length(a: Point, b: Point): Double {
        val dx = b.x.toDouble() - a.x
        val dy = b.y.toDouble() - a.y
        return sqrt(dx * dx + dy * dy)
    }

    /** How long the sides at an inside corner have to be for the corner to go to the crossing of the moved sides; 0 if it cannot. */
    private fun reach(path: PointList, j: Int, k: Int): Double {
        val sin = turnSin(j, k)
        val cos = turnCos(j, k)
        if (sin * distance >= 0 || cos < 0 || path.size <= 2) return 0.0
        // While shrinking only a corner so flat that rounding can move a tip across the other side is taken.
        if (!takesInnerCrossings && (distance > 0 || abs(distance) * (1 - cos) >= 2)) return 0.0
        return abs(distance * sin) + 1.0
    }

    private fun turnCorner(path: PointList, j: Int, k: Int, isLine: Boolean = false) {
        if (path[j] == path[k]) return
        val sin = turnSin(j, k).coerceIn(-1.0, 1.0)
        val cos = turnCos(j, k)
        // Where a ring almost turns back the normals cannot tell the side, but the points can. A line has no side there.
        val isInside = if (cos > ALMOST_BACK) {
            sin * distance < 0
        } else {
            !isLine && orientation(path[k], path[j], path[if (j == path.lastIndex) 0 else j + 1]) * distance < 0
        }
        val p = path[j]
        when {
            isInside -> {
                // These make a part that winds the other way, which the union drops.
                add(p.x + normalX[k] * distance, p.y + normalY[k] * distance)
                out.add(p)
                add(p.x + normalX[j] * distance, p.y + normalY[j] * distance)
            }
            cos > ALMOST_STRAIGHT && join != JoinType.ROUND -> miter(path, j, k, cos)
            join == JoinType.ROUND -> round(path, j, k, atan2(sin, cos))
            join == JoinType.MITER && cos > sharpest - 1 -> miter(path, j, k, cos)
            else -> square(path, j, k)
        }
    }

    private fun miter(path: PointList, j: Int, k: Int, cos: Double) {
        val q = distance / (cos + 1)
        add(path[j].x + (normalX[k] + normalX[j]) * q, path[j].y + (normalY[k] + normalY[j]) * q)
    }

    private fun round(path: PointList, j: Int, k: Int, angle: Double) {
        val steps = ceil(stepsPerRadian * abs(angle)).toInt()
        val p = path[j]
        var dx = normalX[k] * distance
        var dy = normalY[k] * distance
        add(p.x + dx, p.y + dy)
        for (i in 1 until steps) {
            val turned = dx * stepCos - stepSin * dy
            dy = dx * stepSin + dy * stepCos
            dx = turned
            add(p.x + dx, p.y + dy)
        }
        add(p.x + normalX[j] * distance, p.y + normalY[j] * distance)
    }

    /** Cuts the corner straight across, at the distance from it. */
    private fun square(path: PointList, j: Int, k: Int) {
        val sumX = -normalY[k] + normalY[j]
        val sumY = normalX[k] - normalX[j]
        val length = sqrt(sumX * sumX + sumY * sumY)
        val alongX = if (length < SHORTEST) 0.0 else sumX * (1 / length)
        val alongY = if (length < SHORTEST) 0.0 else sumY * (1 / length)
        val reach = abs(distance)
        val tip = RealPoint(path[j].x + reach * alongX, path[j].y + reach * alongY)
        val p1 = RealPoint(tip.x + distance * alongY, tip.y + distance * -alongX)
        val p2 = RealPoint(tip.x + distance * -alongY, tip.y + distance * alongX)
        val p3 = RealPoint(path[k].x + normalX[k] * distance, path[k].y + normalY[k] * distance)
        val p4 = RealPoint(path[j].x + normalX[k] * distance, path[j].y + normalY[k] * distance)
        val at = crossing(p1, p2, p3, p4) ?: tip
        add(at.x, at.y)
        add(tip.x + (tip.x - at.x), tip.y + (tip.y - at.y))
    }

    private fun crossing(a: RealPoint, b: RealPoint, c: RealPoint, d: RealPoint): RealPoint? {
        val dx1 = b.x - a.x
        val dy1 = b.y - a.y
        val dx2 = d.x - c.x
        val dy2 = d.y - c.y
        val determinant = dy1 * dx2 - dy2 * dx1
        if (determinant == 0.0) return null
        val t = ((a.x - c.x) * dy2 - (a.y - c.y) * dx2) / determinant
        return when {
            t <= 0.0 -> a
            t >= 1.0 -> b
            else -> RealPoint(a.x + t * dx1, a.y + t * dy1)
        }
    }

    private fun capEnd(path: PointList, j: Int) {
        val reach = abs(distance)
        add(path[j].x - reach * normalX[j], path[j].y - reach * normalY[j])
        add(path[j].x + reach * normalX[j], path[j].y + reach * normalY[j])
    }

    private companion object {
        const val ALMOST_ZERO = 1e-12
        const val DEFAULT_TOLERANCE = 0.002
        const val ALMOST_BACK = -0.999
        const val ALMOST_STRAIGHT = 0.999
        const val SHORTEST = 0.001
    }
}

/** About how many points the outline of a line gets for each of its own. */
private const val LINE_ROOM = 4

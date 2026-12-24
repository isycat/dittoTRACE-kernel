package dittotrace.geometry

import dittotrace.maths.cos
import dittotrace.maths.rounded
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

/** The eight directions of routing, clockwise on screen from straight up. */
enum class Direction(private val x: Int, private val y: Int) {
    NORTH(0, -1),
    NORTH_EAST(1, -1),
    EAST(1, 0),
    SOUTH_EAST(1, 1),
    SOUTH(0, 1),
    SOUTH_WEST(-1, 1),
    WEST(-1, 0),
    NORTH_WEST(-1, -1),
    ;

    val isDiagonal: Boolean get() = ordinal % 2 == 1
    val opposite: Direction get() = turned(COUNT / 2)

    /** One step this way. */
    val step: Point get() = Point(x, y)

    /** This direction as one bit of a set. */
    val bit: Int get() = 1 shl ordinal

    /** The direction [eighths] of a turn further clockwise. */
    fun turned(eighths: Int): Direction = entries[(ordinal + eighths).mod(COUNT)]

    /** The corner between a line that goes this way and one that goes on the [other] way. */
    fun cornerWith(other: Direction): Corner = when (abs(ordinal - other.ordinal)) {
        0 -> Corner.STRAIGHT
        1, 7 -> Corner.OBTUSE
        2, 6 -> Corner.RIGHT
        3, 5 -> Corner.ACUTE
        else -> Corner.BACK
    }

    companion object {
        private const val COUNT = 8

        /** The direction closest to that of [offset], or null where it has none. */
        fun of(offset: Point): Direction? {
            val across = abs(offset.x.toDouble())
            val along = abs(offset.y.toDouble())
            if (across == 0.0 && along == 0.0) return null
            val x = when {
                along > across * DIAGONAL_SHARE_INVERSE -> 0
                offset.x > 0 -> 1
                else -> -1
            }
            val y = when {
                across > along * DIAGONAL_SHARE_INVERSE -> 0
                offset.y > 0 -> 1
                else -> -1
            }
            return entries.first { it.x == x && it.y == y }
        }

        fun of(segment: Segment): Direction? = of(segment.b - segment.a)
        fun of(arc: Arc): Direction? = of(arc.end - arc.start)

        /** The tangent of 67.5 degrees, halfway between a straight and a diagonal direction. */
        private val DIAGONAL_SHARE_INVERSE = 1.0 + sqrt(2.0)
    }
}

enum class Corner { STRAIGHT, OBTUSE, RIGHT, ACUTE, BACK }

/** How a track turns its corners. */
enum class CornerMode(val isRound: Boolean, val isSquare: Boolean) {
    MITERED_45(isRound = false, isSquare = false),
    ROUNDED_45(isRound = true, isSquare = false),
    MITERED_90(isRound = false, isSquare = true),
    ROUNDED_90(isRound = true, isSquare = true),
}

/** A line from [from] to [to] with one corner, which starts with its diagonal part, or with its short one where corners are square. */
fun cornerTrace(from: Point, to: Point, startsDiagonal: Boolean, mode: CornerMode = CornerMode.MITERED_45): Polyline {
    val line = Polyline()
    val width = abs(to.x - from.x)
    val height = abs(to.y - from.y)
    if (width == 0 || height == 0 || (!mode.isSquare && width == height)) {
        line.add(from)
        line.add(to)
        return line
    }
    val corner = CornerPlan(from, to, width, height)
    when (mode) {
        CornerMode.MITERED_45 -> line.addAll(from, from + (if (startsDiagonal) corner.diagonal else corner.straight), to)
        CornerMode.MITERED_90 -> line.addAll(from, from + corner.squareLeg(startsDiagonal), to)
        CornerMode.ROUNDED_45 -> corner.addRounded45(line, startsDiagonal)
        CornerMode.ROUNDED_90 -> {
            if (width == height) {
                val clockwise = (corner.down == corner.right) != startsDiagonal
                line.add(Arc.ofCenter(from, to, to - corner.squareLeg(startsDiagonal), clockwise))
                return line
            }
            corner.addRounded90(line, startsDiagonal)
        }
    }
    line.simplify()
    return line
}

private fun Polyline.addAll(first: Point, second: Point, third: Point) {
    add(first)
    add(second)
    add(third)
}

private class CornerPlan(private val from: Point, private val to: Point, private val width: Int, private val height: Int) {
    val right = if (to.x > from.x) 1 else -1
    val down = if (to.y > from.y) 1 else -1
    private val isWide = width > height

    /** The part along an axis, and the part at 45 degrees. */
    val straight = if (isWide) Point((width - height) * right, 0) else Point(0, (height - width) * down)
    val diagonal = minOf(width, height).let { Point(it * right, it * down) }

    fun squareLeg(startsShort: Boolean): Point {
        val isLevel = startsShort == (height >= width)
        return if (isLevel) Point(width * right, 0) else Point(0, height * down)
    }

    fun addRounded45(line: Polyline, startsDiagonal: Boolean) {
        val turn = Angle(if (isWide == (right == down)) -EIGHTH else EIGHTH)
        // What is left of the straight part once an arc as long as the diagonal one touches both.
        val rest = abs(width - height) - diagonal.length
        when {
            startsDiagonal && rest >= 0 -> {
                line.addArc(Arc.ofSweep(from, to - straight.resized(rest), turn))
                line.add(to)
            }
            startsDiagonal -> {
                line.add(from)
                line.addArc(Arc.ofSweep(from + diagonal.resized(-rest), to, turn))
            }
            rest >= 0 -> {
                line.add(from)
                line.addArc(Arc.ofSweep(from + straight.resized(rest), to, -turn))
            }
            else -> {
                line.addArc(arcFromStraight(turn))
                line.add(to)
            }
        }
    }

    /** The arc at the start whose radius follows from the straight part, its end moved onto the row or column of [to]. */
    private fun arcFromStraight(turn: Angle): Arc {
        val squared = straight.squaredLength.toDouble()
        val chord = sqrt(2 * squared - 2 * squared * cos(3 * PI / 4))
        val radius = (chord / (2.0 * cos(67.5 * PI / 180.0))).rounded()
        val towardsCenter = straight.toReal().rotated(if (turn > Angle.ZERO) Angle.QUARTER else -Angle.QUARTER)
        val arc = Arc.about(from + towardsCenter.resized(radius.toDouble()).rounded(), from, -turn)
        return when {
            abs(arc.end.y - to.y) < LEAST_ARC_PRECISION -> Arc.ofSweep(arc.start, Point(arc.end.x, to.y), turn)
            abs(arc.end.x - to.x) < LEAST_ARC_PRECISION -> Arc.ofSweep(arc.start, Point(to.x, arc.end.y), turn)
            else -> arc
        }
    }

    private fun Polyline.addArc(arc: Arc) = if (arc.start == arc.end) add(arc.start) else add(arc)

    fun addRounded90(line: Polyline, startsWithArc: Boolean) {
        val radius = minOf(width, height)
        val isSame = right == down
        if (startsWithArc) {
            val end = if (isWide) Point(from.x + radius * right, to.y) else Point(to.x, from.y + radius * down)
            val center = if (isWide) Point(end.x, from.y) else Point(from.x, end.y)
            line.add(Arc.ofCenter(from, end, center, clockwise = isWide == isSame))
            line.add(to)
        } else {
            val start = if (isWide) Point(to.x - radius * right, from.y) else Point(from.x, to.y - radius * down)
            val center = if (isWide) Point(start.x, to.y) else Point(to.x, start.y)
            line.add(from)
            line.add(Arc.ofCenter(start, to, center, clockwise = isWide != isSame))
        }
    }
}

private const val EIGHTH = 45.0
private const val LEAST_ARC_PRECISION = 4

package dittotrace.solver

import dittotrace.maths.atan2
import dittotrace.maths.cos
import dittotrace.maths.hypot
import dittotrace.maths.sin
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Both numbers are the same. */
class Same(internal val first: Int, internal val second: Int) : Relation(intArrayOf(first, second)) {
    override fun error(values: DoubleArray) = values[first] - values[second]

    override fun slopes(values: DoubleArray, slopes: DoubleArray) {
        slopes[0] = 1.0
        slopes[1] = -1.0
    }
}

/** [second] is [first] and [difference]. */
class Apart(private val first: Int, private val second: Int, private val difference: Int) :
    Relation(intArrayOf(first, second, difference)) {
    override fun error(values: DoubleArray) = values[second] - values[first] - values[difference]

    override fun slopes(values: DoubleArray, slopes: DoubleArray) {
        slopes[0] = -1.0
        slopes[1] = 1.0
        slopes[2] = -1.0
    }
}

/** [a] and [b] are [distance] apart. */
class Distance(private val a: PointAt, private val b: PointAt, private val distance: Int) :
    Relation(intArrayOf(a.x, a.y, b.x, b.y, distance)) {
    override fun error(values: DoubleArray) = length(values) - values[distance]

    private fun length(values: DoubleArray) = hypot(values[a.x] - values[b.x], values[a.y] - values[b.y])

    override fun slopes(values: DoubleArray, slopes: DoubleArray) {
        val length = length(values)
        slopes[0] = (values[a.x] - values[b.x]) / length
        slopes[1] = (values[a.y] - values[b.y]) / length
        slopes[2] = -slopes[0]
        slopes[3] = -slopes[1]
        slopes[4] = -1.0
    }

    override fun longestStep(values: DoubleArray, step: DoubleArray, limit: Double): Double {
        val wanted = values[distance]
        val shorter = if (step[distance] < 0) min(limit, -wanted / step[distance]) else limit
        val change = hypot(step[a.x] - step[b.x], step[a.y] - step[b.y])
        val length = length(values)
        return if (change > wanted && change > length) min(shorter, max(length, wanted) / change) else shorter
    }
}

/** How far a point is from an endless line, to its right where above 0. */
private class Offset(x0: Double, y0: Double, val x1: Double, val y1: Double, val x2: Double, val y2: Double) {
    private val x = x0
    private val y = y0
    private val length = hypot(x2 - x1, y2 - y1)
    private val area = -x * (y2 - y1) + y * (x2 - x1) + x1 * y2 - x2 * y1
    val distance = area / length

    /** Writes the slopes for the point, where [scale] is how much of it a number moves, and those for the line from [line] on. */
    fun slopes(slopes: DoubleArray, line: Int, scale: Double = 1.0) {
        val squared = length * length
        val along = (x2 - x1) / length * area
        val across = (y2 - y1) / length * area
        slopes[0] = scale * (y1 - y2) / length
        slopes[1] = scale * (x2 - x1) / length
        slopes[line] = ((y2 - y) * length + along) / squared
        slopes[line + 1] = ((x - x2) * length + across) / squared
        slopes[line + 2] = ((y - y1) * length - along) / squared
        slopes[line + 3] = ((x1 - x) * length - across) / squared
    }

    /** The part of a [step] that turns the triangle of point and line by no more than is good for [wanted] as the distance. */
    fun longestStep(step: DoubleArray, wanted: Double, limit: Double): Double {
        val change = abs(
            (y1 - y2) * step[0] + (x2 - x1) * step[1] + (y2 - y) * step[2] + (x - x2) * step[3] + (y - y1) * step[4] + (x1 - x) * step[5],
        )
        val least = SMALL_PART * wanted * length
        if (change <= max(least, 0.0)) return limit
        val most = max(least, SMALL_PART * abs(area))
        return if (change > most) min(limit, most / change) else limit
    }

    private companion object {
        const val SMALL_PART = 0.3
    }
}

/** [point] is on the endless [line]. */
class OnLine(private val point: PointAt, private val line: LineAt) : Relation(intArrayOf(point.x, point.y) + line.numbers) {
    override fun error(values: DoubleArray) = offset(values, point, line).distance

    override fun slopes(values: DoubleArray, slopes: DoubleArray) = offset(values, point, line).slopes(slopes, line = 2)
}

private fun offset(values: DoubleArray, p: PointAt, line: LineAt) =
    Offset(values[p.x], values[p.y], values[line.start.x], values[line.start.y], values[line.end.x], values[line.end.y])

/** The endless [line] touches the circle around [center], which is to its right where [isRight]. */
class LineTouchesCircle(private val line: LineAt, private val center: PointAt, private val radius: Int, private val isRight: Boolean) :
    Relation(intArrayOf(center.x, center.y) + line.numbers + radius) {
    override fun error(values: DoubleArray) =
        offset(values, center, line).distance - if (isRight) abs(values[radius]) else -abs(values[radius])

    override fun slopes(values: DoubleArray, slopes: DoubleArray) {
        offset(values, center, line).slopes(slopes, line = 2)
        slopes[6] = if (isRight) -1.0 else 1.0
    }

    override fun longestStep(values: DoubleArray, step: DoubleArray, limit: Double): Double {
        val shorter = if (step[radius] < 0) min(limit, -values[radius] / step[radius]) else limit
        return offset(values, center, line).longestStep(DoubleArray(6) { step[numbers[it]] }, values[radius], shorter)
    }
}

/** The middle between [a] and [b] is on the endless [line]. */
class MiddleOnLine(private val a: PointAt, private val b: PointAt, private val line: LineAt) :
    Relation(intArrayOf(a.x, a.y, b.x, b.y) + line.numbers) {
    private fun offset(values: DoubleArray) = Offset(
        (values[a.x] + values[b.x]) / 2,
        (values[a.y] + values[b.y]) / 2,
        values[line.start.x],
        values[line.start.y],
        values[line.end.x],
        values[line.end.y],
    )

    override fun error(values: DoubleArray) = offset(values).distance

    override fun slopes(values: DoubleArray, slopes: DoubleArray) {
        offset(values).slopes(slopes, line = 4, scale = 0.5)
        slopes[2] = slopes[0]
        slopes[3] = slopes[1]
    }
}

/** [point] is as far from [a] as from [b]. */
class Between(private val point: PointAt, private val a: PointAt, private val b: PointAt) :
    Relation(intArrayOf(point.x, point.y, a.x, a.y, b.x, b.y)) {
    override fun error(values: DoubleArray): Double {
        val dx = values[b.x] - values[a.x]
        val dy = values[b.y] - values[a.y]
        return (sumX(values) * dx + sumY(values) * dy) / hypot(dx, dy)
    }

    private fun sumX(values: DoubleArray) = 2 * values[point.x] - values[a.x] - values[b.x]

    private fun sumY(values: DoubleArray) = 2 * values[point.y] - values[a.y] - values[b.y]

    override fun slopes(values: DoubleArray, slopes: DoubleArray) {
        val length = hypot(values[b.x] - values[a.x], values[b.y] - values[a.y])
        val dx = (values[b.x] - values[a.x]) / length
        val dy = (values[b.y] - values[a.y]) / length
        val sumX = sumX(values)
        val sumY = sumY(values)
        val across = (sumX * dy - sumY * dx) / length
        slopes[0] = 2 * dx
        slopes[1] = 2 * dy
        slopes[2] = -dx - across * dy
        slopes[3] = -dy + across * dx
        slopes[4] = -dx + across * dy
        slopes[5] = -dy - across * dx
    }
}

/** Two lines, with an error that is the same however long they were at first. */
abstract class TwoLines internal constructor(internal val first: LineAt, internal val second: LineAt) :
    Relation(first.numbers + second.numbers) {
    private var scale = 1.0

    override fun prepare(values: DoubleArray) {
        val lengths = listOf(first, second).map { hypot(values[it.start.x] - values[it.end.x], values[it.start.y] - values[it.end.y]) }
        scale = 1 / (lengths[0] * lengths[1])
    }

    /** The two directions are given back to front, which makes no difference. */
    internal abstract fun product(dx1: Double, dy1: Double, dx2: Double, dy2: Double): Double

    override fun error(values: DoubleArray) = scale * product(
        values[first.start.x] - values[first.end.x],
        values[first.start.y] - values[first.end.y],
        values[second.start.x] - values[second.end.x],
        values[second.start.y] - values[second.end.y],
    )

    override fun slopes(values: DoubleArray, slopes: DoubleArray) {
        val dx1 = values[first.start.x] - values[first.end.x]
        val dy1 = values[first.start.y] - values[first.end.y]
        val dx2 = values[second.start.x] - values[second.end.x]
        val dy2 = values[second.start.y] - values[second.end.y]
        // The product is linear in each of the four.
        slopes[0] = scale * product(1.0, 0.0, dx2, dy2)
        slopes[1] = scale * product(0.0, 1.0, dx2, dy2)
        slopes[4] = scale * product(dx1, dy1, 1.0, 0.0)
        slopes[5] = scale * product(dx1, dy1, 0.0, 1.0)
        for (i in listOf(0, 1, 4, 5)) slopes[i + 2] = -slopes[i]
    }
}

class Parallel(first: LineAt, second: LineAt) : TwoLines(first, second) {
    override fun product(dx1: Double, dy1: Double, dx2: Double, dy2: Double) = dx1 * dy2 - dy1 * dx2
}

class Perpendicular(first: LineAt, second: LineAt) : TwoLines(first, second) {
    override fun product(dx1: Double, dy1: Double, dx2: Double, dy2: Double) = dx1 * dx2 + dy1 * dy2
}

class EquallyLong(private val first: LineAt, private val second: LineAt) : Relation(first.numbers + second.numbers) {
    private fun length(values: DoubleArray, line: LineAt) =
        hypot(values[line.end.x] - values[line.start.x], values[line.end.y] - values[line.start.y])

    override fun error(values: DoubleArray) = length(values, second) - length(values, first)

    override fun slopes(values: DoubleArray, slopes: DoubleArray) {
        for ((at, line, sign) in listOf(Triple(0, first, -1.0), Triple(4, second, 1.0))) {
            val dx = values[line.start.x] - values[line.end.x]
            val dy = values[line.start.y] - values[line.end.y]
            val length = hypot(dx, dy)
            slopes[at] = nudged(sign * dx / length, dx)
            slopes[at + 1] = nudged(sign * dy / length, dy)
            slopes[at + 2] = -slopes[at]
            slopes[at + 3] = -slopes[at + 1]
        }
    }

    /** Across a line its length does not grow. A hint of a slope lets a line turn all the same where nothing else is left. */
    private fun nudged(slope: Double, along: Double) = if (abs(slope) >= HINT) {
        slope
    } else if (along > 0) {
        HINT
    } else {
        -HINT
    }

    private companion object {
        const val HINT = 1e-10
    }
}

/** The direction of [second] is that of [first] turned by the number [angle] in radians. */
class Turned(private val first: LineAt, private val second: LineAt, private val angle: Int) :
    Relation(first.numbers + second.numbers + angle) {
    override fun error(values: DoubleArray): Double {
        val turned = atan2(values[first.end.y] - values[first.start.y], values[first.end.x] - values[first.start.x]) + values[angle]
        val dx = values[second.end.x] - values[second.start.x]
        val dy = values[second.end.y] - values[second.start.y]
        return atan2(-dx * sin(turned) + dy * cos(turned), dx * cos(turned) + dy * sin(turned))
    }

    override fun slopes(values: DoubleArray, slopes: DoubleArray) {
        for ((at, line, sign) in listOf(Triple(0, first, 1.0), Triple(4, second, -1.0))) {
            val dx = values[line.end.x] - values[line.start.x]
            val dy = values[line.end.y] - values[line.start.y]
            val squared = dx * dx + dy * dy
            slopes[at] = -sign * dy / squared
            slopes[at + 1] = sign * dx / squared
            slopes[at + 2] = -slopes[at]
            slopes[at + 3] = -slopes[at + 1]
        }
        slopes[8] = -1.0
    }

    override fun longestStep(values: DoubleArray, step: DoubleArray, limit: Double): Double {
        val turn = abs(step[angle])
        return if (turn > MOST_TURN) min(limit, MOST_TURN / turn) else limit
    }

    private companion object {
        const val MOST_TURN = PI / 18
    }
}

/** Two circles touch, one within the other where [isInside]. */
class CirclesTouch(
    private val first: PointAt,
    private val firstRadius: Int,
    private val second: PointAt,
    private val secondRadius: Int,
    private val isInside: Boolean,
) : Relation(intArrayOf(first.x, first.y, second.x, second.y, firstRadius, secondRadius)) {
    override fun error(values: DoubleArray): Double {
        val dx = values[first.x] - values[second.x]
        val dy = values[first.y] - values[second.y]
        val squared = dx * dx + dy * dy
        val r1 = values[firstRadius]
        val r2 = values[secondRadius]
        return when {
            squared < SAME_PLACE -> r1 - r2
            isInside -> squared - (r1 - r2) * (r1 - r2)
            else -> squared - (r1 + r2) * (r1 + r2)
        }
    }

    override fun slopes(values: DoubleArray, slopes: DoubleArray) {
        val dx = values[first.x] - values[second.x]
        val dy = values[first.y] - values[second.y]
        if (dx * dx + dy * dy < SAME_PLACE) {
            slopes.fill(0.0)
            slopes[4] = 1.0
            slopes[5] = -1.0
            return
        }
        slopes[0] = 2 * dx
        slopes[1] = 2 * dy
        slopes[2] = -2 * dx
        slopes[3] = -2 * dy
        val r1 = values[firstRadius]
        val r2 = values[secondRadius]
        slopes[4] = if (isInside) 2 * (r2 - r1) else -2 * (r1 + r2)
        slopes[5] = if (isInside) 2 * (r1 - r2) else -2 * (r1 + r2)
    }

    private companion object {
        const val SAME_PLACE = 1e-14
    }
}

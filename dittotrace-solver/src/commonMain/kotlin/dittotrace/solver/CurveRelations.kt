package dittotrace.solver

import dittotrace.maths.cos
import dittotrace.maths.sin
import kotlin.math.sqrt

/** A value and how it grows with each number of a relation. */
internal class Slope(val value: Double, val slopes: DoubleArray) {
    operator fun plus(other: Slope) = Slope(value + other.value, slopes + other.slopes)

    operator fun minus(other: Slope) = Slope(value - other.value, slopes - other.slopes)

    operator fun times(factor: Double) = Slope(value * factor, slopes * factor)

    operator fun times(other: Slope) = Slope(value * other.value, slopes * other.value + other.slopes * value)

    operator fun div(other: Slope) = Slope(
        value / other.value,
        (slopes * other.value - other.slopes * value) * (1 / (other.value * other.value)),
    )

    fun root(): Slope {
        val root = sqrt(value)
        return Slope(root, if (root > 0) slopes * (1 / (2 * root)) else DoubleArray(slopes.size))
    }

    fun sine() = Slope(sin(value), slopes * cos(value))

    fun cosine() = Slope(cos(value), slopes * -sin(value))
}

private fun length(x: Slope, y: Slope) = (x * x + y * y).root()

/** A relation whose slopes come out of the way its error is found. */
abstract class CurveRelation internal constructor(numbers: IntArray) : Relation(numbers) {
    /** The error by the numbers in their order. */
    internal abstract fun formula(numbers: List<Slope>): Slope

    private fun evaluated(values: DoubleArray) =
        formula(List(numbers.size) { i -> Slope(values[numbers[i]], DoubleArray(numbers.size).also { it[i] = 1.0 }) })

    override fun error(values: DoubleArray): Double = evaluated(values).value

    override fun slopes(values: DoubleArray, slopes: DoubleArray) {
        evaluated(values).slopes.copyInto(slopes)
    }
}

/** [point] is on the ellipse: its distances from both foci are twice the large radius. */
class OnEllipse(point: PointAt, ellipse: EllipseAt) : CurveRelation(intArrayOf(point.x, point.y) + ellipse.numbers) {
    override fun formula(numbers: List<Slope>): Slope {
        val (x, y) = numbers
        val (centerX, centerY, focusX, focusY) = numbers.drop(2)
        val near = length(x - focusX, y - focusY)
        val far = length(x + focusX - centerX * 2.0, y + focusY - centerY * 2.0)
        return near + far - largeRadius(focusX - centerX, focusY - centerY, numbers.last()) * 2.0
    }
}

/** An ellipse has its center, a focus and its small radius. */
private const val ELLIPSE_NUMBERS = 5

private fun largeRadius(focusX: Slope, focusY: Slope, smallRadius: Slope) =
    (smallRadius * smallRadius + focusX * focusX + focusY * focusY).root()

/** The endless [line] touches the ellipse: one focus is twice the large radius from the image of the other in the line. */
class LineTouchesEllipse(line: LineAt, ellipse: EllipseAt) : CurveRelation(line.numbers + ellipse.numbers) {
    override fun formula(numbers: List<Slope>): Slope {
        val (startX, startY, endX, endY) = numbers
        val (centerX, centerY, focusX, focusY) = numbers.takeLast(ELLIPSE_NUMBERS)
        val dx = endX - startX
        val dy = endY - startY
        val length = length(dx, dy)
        val acrossX = dy / length
        val acrossY = dx * -1.0 / length
        val twice = ((focusX - startX) * acrossX + (focusY - startY) * acrossY) * 2.0
        val imageX = focusX - acrossX * twice
        val imageY = focusY - acrossY * twice
        val between = length(centerX * 2.0 - focusX - imageX, centerY * 2.0 - focusY - imageY)
        return between - largeRadius(focusX - centerX, focusY - centerY, numbers.last()) * 2.0
    }
}

/** One coordinate of [point] is that of the circle at the number [angle] in radians. */
class OnCircleAt(point: PointAt, center: PointAt, radius: Int, angle: Int, private val isY: Boolean) :
    CurveRelation(intArrayOf(if (isY) point.y else point.x, if (isY) center.y else center.x, radius, angle)) {
    override fun formula(numbers: List<Slope>): Slope {
        val (at, center, radius, angle) = numbers
        return at - center - radius * if (isY) angle.sine() else angle.cosine()
    }
}

/** One coordinate of [point] is that of the ellipse at the number [angle] in radians. */
class OnEllipseAt(point: PointAt, ellipse: EllipseAt, angle: Int, private val isY: Boolean) :
    CurveRelation(intArrayOf(if (isY) point.y else point.x) + ellipse.numbers + angle) {
    override fun formula(numbers: List<Slope>): Slope {
        val at = numbers.first()
        val (centerX, centerY, focusX, focusY) = numbers.drop(1)
        val (small, angle) = numbers.takeLast(2)
        val dx = focusX - centerX
        val dy = focusY - centerY
        val large = largeRadius(dx, dy, small)
        val focal = length(dx, dy)
        val along = large * angle.cosine()
        val across = small * angle.sine()
        // An ellipse without foci apart is a circle, its angles count from the x axis.
        if (focal.value == 0.0) return if (isY) at - centerY - across else at - centerX - along
        return if (isY) at - centerY - (dy * along + dx * across) / focal else at - centerX - (dx * along - dy * across) / focal
    }
}

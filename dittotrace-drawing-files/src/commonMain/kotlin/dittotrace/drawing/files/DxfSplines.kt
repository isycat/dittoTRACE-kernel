package dittotrace.drawing.files

import dittotrace.geometry.Bezier
import dittotrace.geometry.RealPoint

/** The curves of a SPLINE of a DXF file. Null where it lacks its control points, or has too few knots. */
internal fun dxfSpline(entity: DxfEntity): Contour? {
    val degree = entity.int(DEGREE)
    val points = entity.points()
    val knots = entity.numbers(KNOT)
    if (degree < 1 || points.size <= degree || knots.size != points.size + degree + 1) return null
    val weights = entity.numbers(WEIGHT).takeIf { it.size == points.size } ?: List(points.size) { 1.0 }
    val spline = Spline(degree, knots, points.zip(weights) { p, weight -> WeightedPoint(p * weight, weight) })
    val isExact = degree <= CUBIC && weights.all { it == weights[0] }
    return Contour(spline.curves(if (isExact) 1 else STEPS).map(Piece::Curved), isClosed = entity.int(FLAGS) and 1 != 0)
}

private const val WEIGHT = 41
private const val KNOT = 40
private const val FLAGS = 70
private const val DEGREE = 71
private const val CUBIC = 3

/** How many curves stand for each stretch of a spline that is not made of such curves. */
private const val STEPS = 8

/** A point times its [weight]. */
private data class WeightedPoint(val at: RealPoint, val weight: Double) {
    operator fun plus(other: WeightedPoint) = WeightedPoint(at + other.at, weight + other.weight)

    operator fun minus(other: WeightedPoint) = WeightedPoint(at - other.at, weight - other.weight)

    operator fun times(factor: Double) = WeightedPoint(at * factor, weight * factor)
}

private class Spline(val degree: Int, val knots: List<Double>, val points: List<WeightedPoint>) {
    /** How fast this goes at each place, as a spline with a knot less at each end. */
    private val speed: Spline? by lazy {
        if (degree == 0) return@lazy null
        val steps = List(points.size - 1) { i ->
            val span = knots[i + degree + 1] - knots[i + 1]
            (points[i + 1] - points[i]) * (if (span > 0) degree / span else 0.0)
        }
        Spline(degree - 1, knots.subList(1, knots.size - 1), steps)
    }

    /** The point at [t], as the stretch from knot [span] on has it. */
    fun at(t: Double, span: Int): WeightedPoint {
        val near = Array(degree + 1) { points[span - degree + it] }
        for (level in 1..degree) {
            for (i in degree downTo level) {
                val from = knots[span - degree + i]
                val share = (t - from) / (knots[span + 1 + i - level] - from)
                near[i] = near[i - 1] * (1 - share) + near[i] * share
            }
        }
        return near[degree]
    }

    private fun place(t: Double, span: Int): RealPoint = at(t, span).let { it.at / it.weight }

    private fun way(t: Double, span: Int): RealPoint {
        val here = at(t, span)
        val speed = speed?.at(t, span - 1) ?: return RealPoint.ZERO
        return (speed.at - here.at * (speed.weight / here.weight)) / here.weight
    }

    /** Curves with the places and ways of this, [steps] for each stretch between two knots. */
    fun curves(steps: Int): List<Bezier> {
        val curves = ArrayList<Bezier>()
        for (span in degree until points.size) {
            val step = (knots[span + 1] - knots[span]) / steps
            if (step <= 0) continue
            for (i in 0 until steps) {
                val (a, b) = knots[span] + i * step to knots[span] + (i + 1) * step
                val (from, to) = place(a, span) to place(b, span)
                curves += Bezier(from, from + way(a, span) * (step / CUBIC), to - way(b, span) * (step / CUBIC), to)
            }
        }
        return curves
    }
}

package dittotrace.drawing.files

import dittotrace.geometry.Bezier
import dittotrace.geometry.RealPoint
import dittotrace.maths.rounded
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Where a drawing puts what is in it: turned, scaled, slanted and moved. */
internal data class Placing(
    val x: RealPoint = RealPoint(1.0, 0.0),
    val y: RealPoint = RealPoint(0.0, 1.0),
    val at: RealPoint = RealPoint.ZERO,
) {
    /** How much larger areas become; below zero where the placing mirrors. */
    val growth: Double get() = x.cross(y)

    /** How much longer lines become, on the whole. */
    val scale: Double get() = sqrt(abs(growth))

    fun ofWay(p: RealPoint): RealPoint = x * p.x + y * p.y

    fun of(p: RealPoint): RealPoint = ofWay(p) + at

    /** This applied to what [inner] has placed. */
    fun after(inner: Placing): Placing = Placing(ofWay(inner.x), ofWay(inner.y), of(inner.at))

    companion object {
        fun move(x: Double, y: Double): Placing = Placing(at = RealPoint(x, y))

        fun scale(x: Double, y: Double): Placing = Placing(RealPoint(x, 0.0), RealPoint(0.0, y))

        fun turn(degrees: Double): Placing {
            val angle = degrees * PI / HALF_TURN
            return Placing(RealPoint(cos(angle), sin(angle)), RealPoint(-sin(angle), cos(angle)))
        }

        const val HALF_TURN = 180.0
    }
}

/** A part of an outline. */
internal sealed interface Piece {
    val start: RealPoint
    val end: RealPoint

    fun placed(by: Placing): Piece

    data class Straight(override val start: RealPoint, override val end: RealPoint) : Piece {
        override fun placed(by: Placing) = Straight(by.of(start), by.of(end))
    }

    data class Curved(val curve: Bezier) : Piece {
        override val start get() = curve.start
        override val end get() = curve.end

        override fun placed(by: Placing) =
            Curved(Bezier(by.of(curve.start), by.of(curve.firstControl), by.of(curve.secondControl), by.of(curve.end)))
    }

    /** What a circle or a part of it becomes when it is placed: [center] + [x] cos t + [y] sin t, for t from [from] on by [sweep]. */
    data class Round(val center: RealPoint, val x: RealPoint, val y: RealPoint, val from: Double, val sweep: Double) : Piece {
        override val start get() = at(from)
        override val end get() = if (isWhole) start else at(from + sweep)
        val isWhole: Boolean get() = abs(sweep) >= 2 * PI - TINY

        /** Whether it is still round, and not longer one way than the other. */
        val isCircular: Boolean get() = max(abs(x.length - y.length), abs(x.dot(y)) / x.length) <= TINY * x.length

        fun at(t: Double): RealPoint = center + x * cos(t) + y * sin(t)

        private fun wayAt(t: Double): RealPoint = y * cos(t) - x * sin(t)

        override fun placed(by: Placing) = copy(center = by.of(center), x = by.ofWay(x), y = by.ofWay(y))

        /** Curves that are off by less than a hundred thousandth of the radius. */
        fun curves(): List<Bezier> {
            val count = max(1, ceil(abs(sweep) / MOST_TURN - TINY).rounded())
            val step = sweep / count
            val reach = tan(step / 4) * 4 / 3
            return List(count) { i ->
                val (a, b) = from + i * step to from + (i + 1) * step
                Bezier(at(a), at(a) + wayAt(a) * reach, at(b) - wayAt(b) * reach, at(b))
            }
        }
    }

    companion object {
        private const val TINY = 1e-9
        private const val MOST_TURN = PI / 4

        fun circle(center: RealPoint, radius: Double): Round = ellipse(center, radius, radius)

        fun ellipse(center: RealPoint, radiusX: Double, radiusY: Double): Round =
            Round(center, RealPoint(radiusX, 0.0), RealPoint(0.0, radiusY), 0.0, 2 * PI)
    }
}

/** Pieces one after the other. A [isClosed] one ends where it starts. */
internal class Contour(val pieces: List<Piece>, val isClosed: Boolean) {
    fun placed(by: Placing): Contour = Contour(pieces.map { it.placed(by) }, isClosed)

    companion object {
        /** Straight lines from point to point, and back to the first where that is wanted. */
        fun through(points: List<RealPoint>, isClosed: Boolean): Contour {
            val lines = points.zipWithNext { a, b -> Piece.Straight(a, b) }.filter { it.start != it.end }
            val isBack = isClosed && points.size > 1 && points.last() != points.first()
            return Contour(if (isBack) lines + Piece.Straight(points.last(), points.first()) else lines, isClosed)
        }
    }
}

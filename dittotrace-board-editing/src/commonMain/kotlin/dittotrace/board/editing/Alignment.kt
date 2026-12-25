package dittotrace.board.editing

import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.normalized
import dittotrace.geometry.rotated

/** A turn about the origin and then a [shift]. */
data class Alignment(val turn: Angle, val shift: Point) {
    companion object {
        /** So near to each other points are taken to be at one place. */
        private const val NEAR = 10

        /**
         * What brings the points [from] onto those of [to], as pairs in the same order, in quarter turns. Where one shift suits most
         * of them it is that one, and else the mean of all. Null where the points do not tell a direction.
         */
        fun of(from: List<Point>, to: List<Point>): Alignment? {
            require(from.size == to.size) { "Points are aligned in pairs" }
            val turn = turn(from, to) ?: return null
            val shifts = from.indices.map { to[it] - from[it].rotated(turn) }
            val best = shifts.maxBy { shift -> shifts.count { (it - shift).length < NEAR } }
            val isOfMost = shifts.count { (it - best).length < NEAR } > shifts.size / 2
            return Alignment(turn, if (isOfMost) best else mean(shifts))
        }

        private fun turn(from: List<Point>, to: List<Point>): Angle? {
            for (i in from.indices) {
                for (j in i + 1 until from.size) {
                    val (own, wanted) = (from[j] - from[i]) to (to[j] - to[i])
                    if (own.length >= NEAR && wanted.length >= NEAR) return (Angle.of(own) - Angle.of(wanted)).toQuarter()
                }
            }
            return null
        }

        private fun Angle.toQuarter(): Angle {
            val quarters = ((normalized().degrees + Angle.EIGHTH.degrees) / Angle.QUARTER.degrees).toInt()
            return Angle(quarters * Angle.QUARTER.degrees).normalized()
        }

        private fun mean(points: List<Point>): Point =
            Point((points.sumOf { it.x.toLong() } / points.size).toInt(), (points.sumOf { it.y.toLong() } / points.size).toInt())
    }
}

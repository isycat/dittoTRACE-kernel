package dittotrace.solver

/** The numbers of a system that are the coordinates of a point. */
data class PointAt(val x: Int, val y: Int = x + 1)

data class LineAt(val start: PointAt, val end: PointAt) {
    internal val numbers get() = intArrayOf(start.x, start.y, end.x, end.y)
}

/** An ellipse by its center, one focus and its small radius. */
data class EllipseAt(val center: PointAt, val focus: PointAt, val radius: Int) {
    internal val numbers get() = intArrayOf(center.x, center.y, focus.x, focus.y, radius)
}

/** Something that numbers of a system have to do with each other. It holds where its error is 0. */
abstract class Relation internal constructor(internal val numbers: IntArray) {
    /** How much the error counts beside those of others. */
    internal var weight = 1.0
    internal var tag = 0

    /** How far [values] are from holding to this. */
    internal abstract fun error(values: DoubleArray): Double

    /** Writes how the error grows with each of the [numbers] to [slopes]. */
    internal abstract fun slopes(values: DoubleArray, slopes: DoubleArray)

    /** How much of the change [step] of the numbers can be done at once, [limit] at most. */
    internal open fun longestStep(values: DoubleArray, step: DoubleArray, limit: Double): Double = limit

    /** Called as this is taken into a system of [values]. */
    internal open fun prepare(values: DoubleArray) = Unit
}

package dittotrace.board.snapping

import dittotrace.board.Board
import dittotrace.board.LocalGrid
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.RealPoint
import dittotrace.geometry.rotated
import dittotrace.geometry.rounded
import dittotrace.geometry.squaredDistanceTo
import dittotrace.geometry.toReal
import dittotrace.maths.atan2
import dittotrace.maths.cos
import dittotrace.maths.hypot
import dittotrace.maths.rounded
import dittotrace.maths.sin
import dittotrace.snapping.SnapGrid
import kotlin.math.PI
import kotlin.math.abs

private const val WHOLE_TURN = 2 * PI

/** Whether [p] is on the area of the grid. */
fun LocalGrid.covers(p: Point): Boolean {
    val local = toLocal(p)
    return when (val pitch = pitch) {
        is LocalGrid.Square -> abs(local.x) <= pitch.extent.x && abs(local.y) <= pitch.extent.y
        is LocalGrid.Polar -> hypot(local.x, local.y) <= pitch.radius && angleOf(local) <= abs(pitch.sweep.radians)
    }
}

/** The point of the grid nearest to [p], or [p] itself for a grid without lines. */
fun LocalGrid.nearest(p: Point): Point {
    val local = toLocal(p)
    val onGrid = when (val pitch = pitch) {
        is LocalGrid.Square -> {
            if (pitch.spacing.x <= 0 || pitch.spacing.y <= 0) return p
            RealPoint(nearest(local.x, pitch.spacing.x, pitch.extent.x), nearest(local.y, pitch.spacing.y, pitch.extent.y))
        }
        is LocalGrid.Polar -> {
            val turn = pitch.angleSpacing.radians
            if (pitch.ringSpacing <= 0 || turn <= 0.0) return p
            val rings = pitch.radius / pitch.ringSpacing
            val radius = (hypot(local.x, local.y) / pitch.ringSpacing).rounded().coerceIn(0, rings) * pitch.ringSpacing
            val angle = (angleOf(local) / turn).rounded().coerceIn(0, maxOf(0, (pitch.sweep.radians / turn).toInt())) * turn
            RealPoint(radius * cos(angle), radius * sin(angle))
        }
    }
    return (onGrid.rotated(rotation) + at.toReal()).rounded()
}

/** How items stand that follow the grid at [p]: along its lines, or away from the middle of a round one. */
fun LocalGrid.rotationAt(p: Point): Angle =
    if (pitch is LocalGrid.Square || p == at) rotation else (p - at).let { Angle.ofRadians(-atan2(it.y.toDouble(), it.x.toDouble())) }

/** Of the grids [chosen] that cover [p] the one that counts: that of the highest priority, and then the smallest. */
fun Board.gridAt(p: Point, chosen: (LocalGrid) -> Boolean): LocalGrid? = all<LocalGrid>().filter { chosen(it) && it.covers(p) }.foremost()

/** The grids of a board together with the [usual] one, whose points give way to those of a local grid nearer than [reach]. */
internal class GridsOfBoard(private val usual: SnapGrid, private val local: List<LocalGrid>, private val reach: Int) : SnapGrid {
    override fun nearest(p: Point): Point {
        if (local.isEmpty()) return usual.nearest(p)
        local.filter { it.covers(p) }.foremost()?.let { return it.nearest(p) }
        val near = local.map { it.nearest(p) }.filter { it.squaredDistanceTo(p) < reach.toLong() * reach }
        return near.minByOrNull { it.squaredDistanceTo(p) } ?: usual.nearest(p)
    }
}

private fun List<LocalGrid>.foremost(): LocalGrid? = minWithOrNull(compareBy({ -it.priority }, { it.area }))

private val LocalGrid.area: Double
    get() = when (val pitch = pitch) {
        is LocalGrid.Square -> abs(4.0 * pitch.extent.x * pitch.extent.y)
        is LocalGrid.Polar -> pitch.radius.toDouble() * pitch.radius * abs(pitch.sweep.radians) / 2
    }

private fun LocalGrid.toLocal(p: Point): RealPoint = (p - at).toReal().rotated(-rotation)

private fun angleOf(local: RealPoint): Double = atan2(local.y, local.x).let { if (it < 0) it + WHOLE_TURN else it }

private fun nearest(at: Double, step: Int, extent: Int): Double =
    (at / step).rounded().coerceIn(-(extent / step), extent / step) * step.toDouble()

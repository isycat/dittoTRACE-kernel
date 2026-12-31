package dittotrace.board.handles

import dittotrace.board.BoardItem
import dittotrace.board.LocalGrid
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.RealPoint
import dittotrace.geometry.normalized
import dittotrace.geometry.rotated
import dittotrace.geometry.rounded
import dittotrace.handles.PointHandles
import dittotrace.maths.cos
import dittotrace.maths.rounded
import dittotrace.maths.sin
import kotlin.math.abs

/** The middle of a grid, and its corners or the ends and the middle of its outer ring. */
internal class GridHandles(grid: LocalGrid) : PointHandles<LocalGrid, BoardItem>(grid, { it }) {
    override fun LocalGrid.points() = (
        listOf(at) + when (val pitch = pitch) {
            is LocalGrid.Square -> pitch.extent.let { listOf(-it, Point(it.x, -it.y), it, Point(-it.x, it.y)) }.map {
                at +
                    it.rotated(rotation)
            }
            is LocalGrid.Polar -> listOf(Angle.ZERO, pitch.sweep, pitch.sweep / 2.0).map { at + pitch.at(it).rotated(rotation) }
        }
        ).map { it to false }

    private fun LocalGrid.Polar.at(angle: Angle) = RealPoint(radius * cos(angle.radians), radius * sin(angle.radians)).rounded()

    override fun LocalGrid.with(index: Int, to: Point): LocalGrid {
        if (index == 0) return copy(at = to)
        val arm = to - at
        return when (val pitch = pitch) {
            is LocalGrid.Square -> {
                val corner = arm.rotated(-rotation)
                copy(pitch = pitch.copy(extent = Point(maxOf(1, abs(corner.x)), maxOf(1, abs(corner.y)))))
            }
            is LocalGrid.Polar -> {
                val direction = Angle.of(arm)
                val sized = pitch.copy(radius = maxOf(1, arm.length))
                when (index) {
                    1 -> copy(rotation = -direction, pitch = sized.copy(sweep = (pitch.sweep - rotation - direction).normalized()))
                    2 -> copy(pitch = sized.copy(sweep = (direction + rotation).normalized()))
                    else -> copy(rotation = pitch.sweep / 2.0 - direction, pitch = sized)
                }
            }
        }
    }
}

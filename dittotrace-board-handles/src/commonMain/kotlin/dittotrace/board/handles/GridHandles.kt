package dittotrace.board.handles

import dittotrace.board.BoardPicture
import dittotrace.board.LocalGrid
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.RealPoint
import dittotrace.geometry.rotated
import dittotrace.maths.cos
import dittotrace.maths.rounded
import dittotrace.maths.sin
import kotlin.math.abs
import kotlin.math.sign

/** The middle of a grid, and its corners or the ends and the middle of its outer ring. */
internal class GridHandles(grid: LocalGrid) : PointHandles<LocalGrid>(grid, { it }) {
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

/** The corners of a picture of [size], which scale it about its middle, and a point above it that turns it. */
internal class PictureHandles(picture: BoardPicture, private val size: Point) : PointHandles<BoardPicture>(picture, { it }) {
    private val corners = Point(size.x / 2, size.y / 2).let { listOf(-it, Point(it.x, -it.y), it, Point(-it.x, it.y)) }

    override fun BoardPicture.points() = (corners + Point(0, -(size.y * TURNING_ARM).rounded())).map { at + it.rotated(rotation) to false }

    override fun BoardPicture.with(index: Int, to: Point): BoardPicture {
        val arm = to - at
        if (index == corners.size) return copy(rotation = (-Angle.of(arm) - Angle.QUARTER).normalized())
        val corner = corners[index]
        val new = arm.rotated(-rotation).takeIf { it.x.sign == corner.x.sign && it.y.sign == corner.y.sign } ?: Point.ZERO
        val ratio = new.toReal().length / maxOf(1.0, corner.toReal().length)
        val least = TurnedBox.LEAST / minOf(size.x, size.y).toDouble()
        return copy(scale = scale * maxOf(ratio, least))
    }

    private companion object {
        /** How far the point that turns the picture is from its middle, by the height of the picture. */
        const val TURNING_ARM = 0.7
    }
}

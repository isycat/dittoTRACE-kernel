package dittotrace.handles

import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.normalized
import dittotrace.geometry.rotated
import dittotrace.geometry.toReal
import dittotrace.maths.rounded
import kotlin.math.sign

/**
 * The corners of a picture of [size] at [at], which scale it about its middle, and a point above it that turns it. An item is
 * [made] of the place, the turn and how much larger the picture gets, no side of which gets shorter than [least].
 */
class PictureHandles<T>(
    private val at: Point,
    private val size: Point,
    private val rotation: Angle,
    private val least: Int,
    private val made: (at: Point, rotation: Angle, ratio: Double) -> T,
) : ItemHandles<T> {
    private val corners = Point(size.x / 2, size.y / 2).let { listOf(-it, Point(it.x, -it.y), it, Point(-it.x, it.y)) }
    private val points = (corners + Point(0, -(size.y * TURNING_ARM).rounded())).map { at + it.rotated(rotation) }

    override val all: List<Handle> get() = points.mapIndexed { i, at -> Handle(HandleId(i), at) }

    override fun moved(id: HandleId, to: Point): T {
        val arm = to - at
        if (id.index == corners.size) return made(at, (-Angle.of(arm) - Angle.QUARTER).normalized(), 1.0)
        val corner = corners[id.index]
        val new = arm.rotated(-rotation).takeIf { it.x.sign == corner.x.sign && it.y.sign == corner.y.sign } ?: Point.ZERO
        val ratio = new.toReal().length / maxOf(1.0, corner.toReal().length)
        return made(at, rotation, maxOf(ratio, least / minOf(size.x, size.y).toDouble()))
    }

    /** The handles of a picture do not go together: the last of [ids] counts. */
    override fun shifted(ids: Set<HandleId>, way: Point): T =
        ids.maxOrNull()?.let { moved(it, points[it.index] + way) } ?: made(at, rotation, 1.0)

    private companion object {
        /** How far the point that turns the picture is from its middle, by the height of the picture. */
        const val TURNING_ARM = 0.7
    }
}

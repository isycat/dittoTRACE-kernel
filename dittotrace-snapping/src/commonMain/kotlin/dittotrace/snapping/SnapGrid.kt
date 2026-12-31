package dittotrace.snapping

import dittotrace.geometry.Arc
import dittotrace.geometry.Line
import dittotrace.geometry.Point
import dittotrace.geometry.RealPoint
import dittotrace.geometry.Segment
import dittotrace.geometry.first
import dittotrace.geometry.lineCrossing
import dittotrace.geometry.meetings
import dittotrace.geometry.rounded
import dittotrace.geometry.squaredDistanceTo
import dittotrace.geometry.toReal
import dittotrace.maths.atan2
import dittotrace.maths.cos
import dittotrace.maths.rounded
import dittotrace.maths.sin
import dittotrace.model.Uuid
import dittotrace.snapping.SnapCandidate.Nature
import dittotrace.snapping.SnapCandidate.Tier
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor

/** The points of a grid. */
fun interface SnapGrid {
    fun nearest(p: Point): Point
}

/**
 * A grid without end whose points are [step] apart, one of them at [origin]. The lines through [axes] count as lines of the
 * grid too.
 */
data class EvenGrid(val step: Point, val origin: Point = Point.ZERO, val axes: Point? = null) : SnapGrid {
    override fun nearest(p: Point): Point = Point(
        nearest(p.x, step.x, origin.x, axes?.x),
        nearest(p.y, step.y, origin.y, axes?.y),
    )

    private fun nearest(at: Int, step: Int, origin: Int, axis: Int?): Int {
        val onGrid = ((at - origin).toDouble() / step).rounded() * step + origin
        return if (axis != null && abs(axis - at) < abs(onGrid - at)) axis else onGrid
    }
}

/** The end of [segment], or where it meets a line of the grid or a diagonal near [p], whichever is nearest. */
fun SnapGrid.nearestOn(segment: Segment, p: Point): Point = nearest(p).let { onGrid ->
    val met = crossingLines(onGrid).mapNotNull(segment::lineCrossing).filter {
        segment.nearestPoint(it).squaredDistanceTo(it) <= OFF_SEGMENT
    }
    nearestOf(p, onGrid, segment.a, segment.b, met)
}

/** The end of [arc], or where it meets a line of the grid or a diagonal near [p], whichever is nearest. */
fun SnapGrid.nearestOn(arc: Arc, p: Point): Point = nearest(p).let { onGrid ->
    nearestOf(p, onGrid, arc.start, arc.end, crossingLines(onGrid).flatMap { arc.meetings(Line(it)) })
}

private fun nearestOf(p: Point, onGrid: Point, start: Point, end: Point, met: List<Point>): Point =
    (listOf(start, end).map { it to it.squaredDistanceTo(p) } + met.map { it to it.squaredDistanceTo(onGrid) }).minBy { it.second }.first

private fun crossingLines(at: Point): List<Segment> =
    listOf(Point(1, 0), Point(0, 1), Point(1, 1), Point(1, -1)).map { Segment(at, at + it) }

/** How far off a segment a rounded crossing can lie, squared. */
private const val OFF_SEGMENT = 4L

/** The upright and the level line of the grid nearest to [at]. */
fun SnapGrid.candidates(at: Point, range: SnapRange): List<SnapCandidate> {
    val nearest = nearest(at)
    fun line(kind: SnapId.Kind, place: SnapPlace, distance: Int) =
        SnapCandidate(SnapId(kind, Uuid.NIL), Tier.GRID, Nature.GRID_AXIS, place, abs(distance) / range.scale)
    return listOf(
        line(SnapId.Kind.GRID_X, SnapPlace.AtX(nearest.x), nearest.x - at.x),
        line(SnapId.Kind.GRID_Y, SnapPlace.AtY(nearest.y), nearest.y - at.y),
    )
}

/** Holds a point on the rays from [origin] whose angles are whole multiples of [step] degrees. */
data class SnapAngles(val origin: Point, val step: Double) {
    /** The rays on both sides of [at], and on each the point nearest to a line of [grid]. */
    fun candidates(at: Point, range: SnapRange, grid: SnapGrid? = null): List<SnapCandidate> {
        if (step <= 0.0 || at == origin) return emptyList()
        val delta = (at - origin).toReal()
        val turn = step * PI / HALF_TURN
        val lower = floor(atan2(delta.y, delta.x) / turn).toInt()
        return listOf(lower, lower + 1).flatMap { branch ->
            val direction = RealPoint(cos(branch * turn), sin(branch * turn))
            val ray = SnapCandidate(
                SnapId(SnapId.Kind.ANGLE_BRANCH, Uuid.NIL, branch = branch),
                Tier.ANGLE,
                Nature.ANGLE_BRANCH,
                SnapPlace.Along(origin, direction),
                abs(delta.cross(direction)) / range.scale,
            )
            listOfNotNull(ray, grid?.let { onGrid(it, at, direction, branch, range) })
        }
    }

    /** The lines of the grid beside the point cross a slanted ray far from it, so those beside its place on the ray count. */
    private fun onGrid(grid: SnapGrid, at: Point, direction: RealPoint, branch: Int, range: SnapRange): SnapCandidate {
        val start = origin.toReal()
        val onRay = start + direction * (at - origin).toReal().dot(direction)
        val offset = grid.nearest(onRay.rounded()).toReal() - start
        val crossings = listOf(offset.x to direction.x, offset.y to direction.y)
            .filter { (_, along) -> abs(along) >= LEAST_SLOPE }
            .map { (way, along) -> start + direction * (way / along) }
        val nearest = crossings.minByOrNull { (it - onRay).squaredLength } ?: onRay
        return SnapCandidate(
            SnapId(SnapId.Kind.ANGLE_GRID, Uuid.NIL, branch = branch),
            Tier.GRID,
            Nature.GRID_AXIS,
            SnapPlace.At(nearest.rounded()),
            (nearest - at.toReal()).length / range.scale,
        )
    }

    private companion object {
        const val HALF_TURN = 180.0

        /** A ray flatter than this never crosses the lines that go along with it. */
        const val LEAST_SLOPE = 1e-9
    }
}

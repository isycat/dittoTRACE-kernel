package dittotrace.snapping

import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.distanceTo
import dittotrace.geometry.toReal
import dittotrace.maths.rounded
import dittotrace.model.Uuid
import dittotrace.snapping.SnapCandidate.Nature
import dittotrace.snapping.SnapCandidate.Tier
import kotlin.math.abs

/** How near things are snapped to: [scale] is that on the screen, and [near] the same with regard to the grid. */
data class SnapRange(val scale: Double, val near: Int, private val hold: Int) {
    /** How near a point has to be to be snapped to, and how far off it is let go of. */
    val catch: Int get() = maxOf(0, near - hold)
    val release: Int get() = near + hold

    companion object {
        /** For a screen whose pixels are [pixel] wide on the board, and a grid of which lines are seen every [visibleStep]. */
        fun of(pixel: Double, visibleStep: Int? = null): SnapRange {
            val scale = SnapResolver.SCREEN_RADIUS * pixel
            val near = if (visibleStep == null) scale else minOf(scale, visibleStep.toDouble())
            return SnapRange(scale, near.rounded(), (SnapResolver.SCREEN_RADIUS * SnapResolver.DEFAULT_HOLD * pixel).rounded())
        }
    }
}

/** Lines through the point last snapped to, in [directions] that no two of are parallel. */
data class SnapLines(val origin: Point, val directions: List<Point> = LEVEL_AND_UPRIGHT) {
    /** The lines near [at]. One that was [held] before is let go of later. */
    fun candidates(at: Point, range: SnapRange, held: Set<SnapId> = emptySet()): List<SnapCandidate> =
        directions.mapIndexedNotNull { index, direction ->
            val id = SnapId.of(SnapId.Kind.CONSTRUCTION, origin, index)
            val away = abs((at - origin).cross(direction).toDouble()) / direction.toReal().length
            if (away > if (id in held) range.release else range.near) return@mapIndexedNotNull null
            val place = SnapPlace.Along(origin, direction.toReal())
            SnapCandidate(id, Tier.OBJECT, Nature.EXTENSION, place, away / range.scale)
        }

    /** The lines after [at] has been snapped to: the same ones where it is on them, or else those through it. */
    fun after(at: Point): SnapLines = if (at != origin && directions.any { (at - origin).cross(it) == 0L }) this else copy(origin = at)

    private companion object {
        val LEVEL_AND_UPRIGHT = listOf(Point(1, 0), Point(0, 1))
    }
}

/** What stays where it is of an [item] with one point moved: other [points] and [sides] of it, and [leg], the end beside the point. */
data class OwnShape(
    val item: Uuid,
    val leg: Point? = null,
    val points: List<Point> = emptyList(),
    val sides: List<Segment> = emptyList(),
) {
    private val id get() = SnapId(SnapId.Kind.ITEM, item)

    val paths: List<SnapPath> get() = sides.mapIndexed { i, side -> SnapPath(id.derived(SnapId.Kind.OWN_SEGMENT, i), side) }

    fun candidates(at: Point, range: SnapRange): List<SnapCandidate> {
        fun candidate(id: SnapId, own: Point) =
            SnapCandidate(id, Tier.OBJECT, Nature.ANCHOR, SnapPlace.At(own), own.distanceTo(at) / range.scale)
                .takeIf { own.distanceTo(at) <= range.near }
        return listOfNotNull(leg?.let { candidate(id.derived(SnapId.Kind.OWN_END), it) }) +
            points.mapIndexedNotNull { i, own -> candidate(id.derived(SnapId.Kind.OWN_POINT, i), own) }
    }
}

/** What items with these bounds are held by at [p]: its nearest side or middle on either axis. */
fun Box.heldAt(p: Point): SnapSource.Held.Bounds {
    fun nearest(at: Int, vararg features: Int) = features.indices.minBy { abs(at.toLong() - features[it]) }
    return SnapSource.Held.Bounds(nearest(p.x, left, center.x, right), nearest(p.y, top, center.y, bottom))
}

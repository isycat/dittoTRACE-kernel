package dittotrace.snapping

import dittotrace.geometry.Box
import dittotrace.geometry.Curve
import dittotrace.geometry.Point
import dittotrace.geometry.RealPoint
import dittotrace.model.Uuid

/** Where something to snap to lets the point be. */
sealed interface SnapPlace {
    /** Only at [point]. */
    data class At(val point: Point) : SnapPlace

    data class AtX(val x: Int) : SnapPlace

    data class AtY(val y: Int) : SnapPlace

    /** Anywhere on the endless line through [through] in a [direction] of any length. */
    data class Along(val through: Point, val direction: RealPoint) : SnapPlace

    data class On(val curve: Curve) : SnapPlace

    /** How many of the two ways to move this takes away. */
    val taken: Int get() = if (this is At) 2 else 1
}

/** A line to draw that shows what the point has snapped to; a [isGap] line measures a gap. */
data class SnapGuide(val start: Point, val end: Point, val isGap: Boolean = false)

/**
 * Something the moved point can snap to. [offset] is how far away it is, as a part of the distance within which things are
 * snapped to, and a lower [affinity] goes better with the part of the moved items that is held.
 */
data class SnapCandidate(
    val id: SnapId,
    val tier: Tier,
    val nature: Nature,
    val place: SnapPlace,
    val offset: Double,
    val affinity: Int = 0,
    val guides: List<SnapGuide> = emptyList(),
) {
    /** What goes before what, whatever the distance. */
    enum class Tier { AUTHORED, ANGLE, OBJECT, GRID, CURSOR }

    /** What it is, where one with a lower [rank] goes before the others of its tier. */
    enum class Nature(internal val rank: Int) {
        ANCHOR(rank = 0),
        CONSTRUCTED_POINT(rank = 1),
        CROSSING(rank = 1),
        CONTACT(rank = 2),
        LAYOUT(rank = 3),
        CURVE(rank = 4),
        EXTENSION(rank = 5),
        ANGLE_BRANCH(rank = 0),
        GRID_AXIS(rank = 0),
        CURSOR(rank = 0),
    }
}

/** What is being moved: the point at [at], and what goes with it. */
data class SnapSource(
    val at: Point,
    /** The other end of the segment whose end is moved. */
    val leg: Point? = null,
    /** What moves as well, and so is nothing to snap to. */
    val moving: Set<SnapId> = emptySet(),
    /** The one item that is moved. */
    val item: Uuid? = null,
    /** The box around the moved items, where they were when the point was at [grip], or where they are now if that is null. */
    val bounds: Box? = null,
    val grip: Point? = null,
    val held: Held? = null,
) {
    /** What the moved items are held by. */
    sealed interface Held {
        /** By a point of their box: 0 for its left or top, 1 for its middle and 2 for its right or bottom. */
        data class Bounds(val x: Int, val y: Int) : Held

        /** By a point that wants to line up with others of its kind. */
        data object Anchor : Held
    }

    /** The box around the moved items with the point where it is now. */
    val boundsNow: Box? get() = if (bounds == null || grip == null) bounds else bounds.moved(at - grip)
}

data class SnapResult(
    val status: Status,
    val at: Point,
    /** In how many ways the point can still move without letting go of anything. */
    val freedom: Int = 2,
    val accepted: List<SnapId> = emptyList(),
    val guides: List<SnapGuide> = emptyList(),
) {
    enum class Status {
        OK,

        /** The moved items break their own relations wherever they are. */
        BASE_CONFLICT,
        IMPOSSIBLE,

        /** Time ran out before all candidates were tried. The rest of the result still holds. */
        OUT_OF_TIME,
    }
}

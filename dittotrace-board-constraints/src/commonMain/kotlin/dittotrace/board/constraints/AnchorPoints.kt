package dittotrace.board.constraints

import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.board.Dimension
import dittotrace.board.Pad
import dittotrace.drawing.Figure
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.angleTo
import dittotrace.geometry.corners
import dittotrace.geometry.squaredDistanceTo
import dittotrace.geometry.toList

/** A place on an item that constraints can hold. [index] tells the corners of one item apart. */
data class AnchorPoint(val anchor: Constraint.Anchor, val at: Point, val index: Int = 0) {
    fun of(item: BoardItem): Constraint.Member = Constraint.Member(item.id, anchor, index)
}

/** Whether constraints can be about this item. */
val BoardItem.isConstrainable: Boolean get() = this is BoardShape || this is Pad || this is Dimension

/** The places on this item that constraints can hold. */
fun BoardItem.anchorPoints(): List<AnchorPoint> = when (this) {
    is BoardShape -> figure.anchorPoints()
    is Dimension -> listOfNotNull(
        AnchorPoint(Constraint.Anchor.START, start),
        AnchorPoint(Constraint.Anchor.END, end).takeIf { kind is Dimension.Straight || kind is Dimension.Radial },
    )
    is Pad -> listOf(AnchorPoint(Constraint.Anchor.CENTER, at))
    else -> emptyList()
}

private fun Figure.anchorPoints(): List<AnchorPoint> {
    fun ends(start: Point, end: Point) = listOf(AnchorPoint(Constraint.Anchor.START, start), AnchorPoint(Constraint.Anchor.END, end))
    fun center(at: Point) = AnchorPoint(Constraint.Anchor.CENTER, at)
    return when (this) {
        is Figure.Segment -> ends(start, end)
        is Figure.Bezier -> ends(start, end)
        is Figure.Arc -> ends(start, end) + center(center)
        is Figure.Circle -> listOf(center(center))
        is Figure.Ellipse -> if (isArc) curve().run { ends(start, end) + center(center) } else listOf(center(center))
        is Figure.Rectangle -> box.corners().toList().mapIndexed { i, at -> AnchorPoint(Constraint.Anchor.VERTEX, at, i) }
        is Figure.Polygon -> corners().mapIndexed { i, at -> AnchorPoint(Constraint.Anchor.VERTEX, at, i) }
    }
}

/** The corners of a polygon that constraints can hold: none where it has arcs. */
internal fun Figure.Polygon.corners(): List<Point> = if (line.arcs.isEmpty()) line.points.toList() else emptyList()

/** The angle in degrees of the corner that two lines make where their nearest ends are. */
fun cornerAngle(a: Segment, b: Segment): Double {
    val ends = listOf(a.a, a.b)
    val others = listOf(b.a, b.b)
    var corner = 0 to 0
    var least = Long.MAX_VALUE
    for (i in 0..1) {
        for (j in 0..1) {
            val distance = ends[i].squaredDistanceTo(others[j])
            if (distance < least) {
                least = distance
                corner = i to j
            }
        }
    }
    val (i, j) = corner
    return Segment(ends[i], ends[1 - i]).angleTo(Segment(others[j], others[1 - j])).degrees
}

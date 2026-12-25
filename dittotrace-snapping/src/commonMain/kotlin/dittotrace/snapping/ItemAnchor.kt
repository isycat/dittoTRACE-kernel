package dittotrace.snapping

import dittotrace.drawing.Figure
import dittotrace.geometry.Arc
import dittotrace.geometry.Circle
import dittotrace.geometry.KeyPoint
import dittotrace.geometry.KeyPointKind
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Ray
import dittotrace.geometry.Segment
import dittotrace.geometry.corners
import dittotrace.geometry.distanceTo
import dittotrace.geometry.keyPoints
import dittotrace.geometry.nearestPoint
import dittotrace.geometry.rotated
import dittotrace.geometry.squaredDistanceTo
import dittotrace.geometry.toList
import dittotrace.model.Uuid
import dittotrace.snapping.ItemAnchor.Companion.corner
import dittotrace.snapping.ItemAnchor.Companion.end
import dittotrace.snapping.ItemAnchor.Companion.middle
import dittotrace.snapping.ItemAnchor.Companion.origin
import dittotrace.snapping.ItemAnchor.Role

/** A point of an item that it is held by when it is dragged, or that others snap to if it [isTarget]. */
data class ItemAnchor(val at: Point, val role: Role, val isTarget: Boolean = true, val kind: KeyPointKind? = null) {
    enum class Role { ORIGIN, CORNER, OUTLINE }

    companion object {
        fun origin(at: Point): ItemAnchor = ItemAnchor(at, Role.ORIGIN, kind = KeyPointKind.CENTER)

        fun corner(at: Point): ItemAnchor = ItemAnchor(at, Role.CORNER, kind = KeyPointKind.CORNER)

        fun end(at: Point): ItemAnchor = ItemAnchor(at, Role.CORNER, kind = KeyPointKind.END)

        fun middle(at: Point): ItemAnchor = ItemAnchor(at, Role.CORNER, kind = KeyPointKind.MIDDLE)

        /** A centre to drag something by that nothing snaps to. */
        fun centerOf(at: Point): ItemAnchor = origin(at).copy(isTarget = false)
    }
}

/** What dragged items are held by: a point, and how that lies in their box. */
data class DragOrigin(val at: Point, val held: SnapSource.Held? = null)

/**
 * What dragged items are best held by at [at]: the nearest of their places and corners, or if those are farther than
 * [cornerReach], the nearest point on their outline.
 */
fun <T> List<T>.nearestTo(at: Point, cornerReach: Int, anchorOf: (T) -> ItemAnchor): T? {
    fun nearest(isOutline: Boolean) =
        filter { (anchorOf(it).role == Role.OUTLINE) == isOutline }.minByOrNull { anchorOf(it).at.squaredDistanceTo(at) }
    val corner = nearest(isOutline = false)
    val outline = nearest(isOutline = true) ?: return corner
    if (corner == null) return outline
    val distance = anchorOf(corner).at.distanceTo(at)
    return if (distance > cornerReach && anchorOf(outline).at.distanceTo(at) < distance) outline else corner
}

/** The points of a shape for a cursor at [near]. */
fun Figure.anchors(near: Point): List<ItemAnchor> = when (this) {
    is Figure.Segment -> listOf(end(start), end(end), middle(Segment(start, end).center))
    is Figure.Arc -> listOf(end(start), end(end), middle(mid), origin(center))
    is Figure.Circle -> listOf(origin(center)) + outline(Circle(center, radius).keyPoints(withCenter = false))
    is Figure.Rectangle -> quadAnchors(box.corners().toList())
    is Figure.Bezier -> listOf(end(start), end(end))
    is Figure.Ellipse -> if (isArc) {
        curve().let { listOf(end(it.start), end(it.end), origin(center)) }
    } else {
        val tips = listOf(Point(majorRadius, 0), Point(0, minorRadius)).map { it.rotated(-rotation) }
        val points = tips.flatMap { listOf(center + it, center - it) }
        listOf(origin(center)) + outline(points.map { KeyPoint(it, KeyPointKind.QUADRANT) })
    }
    is Figure.Polygon -> linesAnchors(listOf(line), near)
}

/** The corners of closed lines, and to drag them by, the nearest point on any of them. */
fun linesAnchors(lines: List<Polyline>, near: Point): List<ItemAnchor> {
    val nearest =
        lines.filter { it.size > 0 }.map { it.nearestPoint(near) }.minByOrNull { it.squaredDistanceTo(near) } ?: return emptyList()
    return lines.flatMap { it.points.toList() }.map(::corner) + ItemAnchor(nearest, Role.OUTLINE, isTarget = false)
}

/** The centre of a shape with four [corners], they themselves and the middles of its sides. */
fun quadAnchors(corners: List<Point>): List<ItemAnchor> = buildList {
    add(ItemAnchor(Segment(corners[0], corners[2]).center, Role.CORNER, kind = KeyPointKind.CENTER))
    corners.forEachIndexed { i, at ->
        add(corner(at))
        add(middle(Segment(at, corners[(i + 1) % corners.size]).center))
    }
}

/** The [points] as places on an outline. */
fun outline(points: List<KeyPoint>): List<ItemAnchor> = points.map { ItemAnchor(it.at, Role.OUTLINE, kind = it.kind) }

/** The middle of a shape that is round or a rectangle. */
val Figure.center: Point? get() = when (this) {
    is Figure.Arc -> center
    is Figure.Circle -> center
    is Figure.Rectangle -> box.center
    is Figure.Ellipse -> center
    else -> null
}

/** How the line of an [item] of this shape goes on past its ends. */
fun Figure.extensions(item: Uuid): List<SnapPath> {
    val id = SnapId(SnapId.Kind.CONSTRUCTION, item)
    return when (this) {
        is Figure.Segment -> listOf(
            SnapPath(id, Ray(start, start * 2 - end), isExtension = true),
            SnapPath(id.copy(branch = 1), Ray(end, end * 2 - start), isExtension = true),
        )
        is Figure.Arc -> listOf(SnapPath(id, Arc(start, center * 2 - mid, end, 0), isExtension = true))
        else -> emptyList()
    }
}

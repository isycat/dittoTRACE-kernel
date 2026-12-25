package dittotrace.board.snapping

import dittotrace.board.AlignmentTarget
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.Dimension
import dittotrace.board.DrillMap
import dittotrace.board.LocalGrid
import dittotrace.board.PadShape
import dittotrace.board.PlacedPad
import dittotrace.board.ReferencePoint
import dittotrace.board.Track
import dittotrace.board.TrackArc
import dittotrace.board.bar
import dittotrace.board.knee
import dittotrace.board.snapping.ItemAnchor.Role
import dittotrace.board.view.BarcodeForm
import dittotrace.board.view.DimensionForm
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PictureForm
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TableForm
import dittotrace.board.view.TextBoxForm
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.drawing.Figure
import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Circle
import dittotrace.geometry.Disc
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.KeyPoint
import dittotrace.geometry.KeyPointKind
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.keyPoints
import dittotrace.geometry.rotated
import dittotrace.model.Layer

/** A point of an item that it is held by when it is dragged, or that others snap to if it [isTarget]. */
data class ItemAnchor(val at: Point, val role: Role, val isTarget: Boolean = true, val kind: KeyPointKind? = null) {
    enum class Role { ORIGIN, CORNER, OUTLINE }
}

/**
 * The points of an item for a cursor at [near]. To drag it by, with [isSource], a pad has only its place, and an arc not its
 * centre, which is seldom on the grid.
 */
fun PlacedItem.anchors(near: Point, isSource: Boolean = false): List<ItemAnchor> = when (this) {
    is TrackItem -> trackAnchors(item, isSource)
    is ViaItem -> listOf(origin(item.at))
    is PadItem -> listOf(origin(placed.at)) + if (isSource) emptyList() else placed.outlineAnchors()
    is ZoneItem -> linesAnchors(item.outline?.contours.orEmpty(), near)
    is FootprintItem -> footprintAnchors(this, near, isSource)
    is DrawnItem -> when (val form = form) {
        is TextBoxForm -> quadAnchors(form.corners)
        is TableForm -> form.outerCorners().map(::corner) + centerOf(form.box.center)
        is DimensionForm -> dimensionAnchors(form)
        is PictureForm -> quadAnchors(form.box.corners().toList())
        is BarcodeForm -> quadAnchors(form.box.corners().toList()) + centerOf(form.source.at)
        else -> item.anchors(near)
    }
}

/** The points of something that is drawn just where its values say. */
internal fun BoardItem.anchors(near: Point): List<ItemAnchor> = when (this) {
    is BoardShape -> figureAnchors(figure, near)
    is BoardText -> listOf(origin(at).copy(isTarget = false))
    is AlignmentTarget -> listOf(origin(at))
    is ReferencePoint -> listOf(origin(at))
    is DrillMap -> listOf(origin(offset))
    is LocalGrid -> gridAnchors(this)
    else -> emptyList()
}

private fun origin(at: Point) = ItemAnchor(at, Role.ORIGIN, kind = KeyPointKind.CENTER)

private fun corner(at: Point) = ItemAnchor(at, Role.CORNER, kind = KeyPointKind.CORNER)

private fun end(at: Point) = ItemAnchor(at, Role.CORNER, kind = KeyPointKind.END)

private fun middle(at: Point) = ItemAnchor(at, Role.CORNER, kind = KeyPointKind.MIDDLE)

/** A centre to drag something by that nothing snaps to. */
private fun centerOf(at: Point) = origin(at).copy(isTarget = false)

private fun outline(points: List<KeyPoint>) = points.map { ItemAnchor(it.at, Role.OUTLINE, kind = it.kind) }

private fun trackAnchors(track: Track, isSource: Boolean): List<ItemAnchor> = buildList {
    add(end(track.start))
    add(end(track.end))
    if (track is TrackArc) {
        add(middle(track.mid))
        if (!isSource) add(centerOf(Arc(track.start, track.mid, track.end, 0).center))
    } else {
        add(ItemAnchor(Segment(track.start, track.end).center, Role.ORIGIN, isTarget = false, kind = KeyPointKind.MIDDLE))
    }
}

private fun footprintAnchors(item: FootprintItem, near: Point, isSource: Boolean): List<ItemAnchor> = buildList {
    val center = item.form.boxWithoutTexts.center
    add(origin(item.item.at))
    if (center != item.item.at) add(origin(center))
    if (!isSource) return@buildList
    for (pad in item.pads) if (near in pad.box) add(origin(pad.placed.at))
    item.form.placed.points.mapTo(this) { origin(it.at) }
}

private fun figureAnchors(figure: Figure, near: Point): List<ItemAnchor> = when (figure) {
    is Figure.Segment -> listOf(end(figure.start), end(figure.end), middle(Segment(figure.start, figure.end).center))
    is Figure.Arc -> listOf(end(figure.start), end(figure.end), middle(figure.mid), origin(figure.center))
    is Figure.Circle -> listOf(origin(figure.center)) + outline(Circle(figure.center, figure.radius).keyPoints(withCenter = false))
    is Figure.Rectangle -> quadAnchors(figure.box.corners().toList())
    is Figure.Bezier -> listOf(end(figure.start), end(figure.end))
    is Figure.Ellipse -> if (figure.isArc) {
        figure.curve().let { listOf(end(it.start), end(it.end), origin(figure.center)) }
    } else {
        val tips = listOf(Point(figure.majorRadius, 0), Point(0, figure.minorRadius)).map { it.rotated(-figure.rotation) }
        val points = tips.flatMap { listOf(figure.center + it, figure.center - it) }
        listOf(origin(figure.center)) + outline(points.map { KeyPoint(it, KeyPointKind.QUADRANT) })
    }
    is Figure.Polygon -> linesAnchors(listOf(figure.line), near)
}

/** The corners of closed lines, and to drag them by, the nearest point on any of them. */
private fun linesAnchors(lines: List<Polyline>, near: Point): List<ItemAnchor> {
    val nearest =
        lines.filter { it.size > 0 }.map { it.nearestPoint(near) }.minByOrNull { it.squaredDistanceTo(near) } ?: return emptyList()
    return lines.flatMap { it.points.toList() }.map(::corner) + ItemAnchor(nearest, Role.OUTLINE, isTarget = false)
}

/** The centre of a shape with four [corners], they themselves and the middles of its sides. */
private fun quadAnchors(corners: List<Point>): List<ItemAnchor> = buildList {
    add(ItemAnchor(Segment(corners[0], corners[2]).center, Role.CORNER, kind = KeyPointKind.CENTER))
    corners.forEachIndexed { i, at ->
        add(corner(at))
        add(middle(Segment(at, corners[(i + 1) % corners.size]).center))
    }
}

private fun dimensionAnchors(form: DimensionForm): List<ItemAnchor> {
    val source = form.source
    val points = listOf(source.start, source.end) + when (source.kind) {
        is Dimension.Straight -> source.bar?.let { listOf(it.a, it.b) }.orEmpty()
        is Dimension.Radial -> listOfNotNull(source.knee, source.text.at)
        is Dimension.Leader -> listOf(source.text.at)
        Dimension.Center -> (source.end - source.start).let { arm ->
            listOf(Angle.QUARTER, Angle.HALF, -Angle.QUARTER).map { source.start + arm.rotated(it) }
        }
    }
    return points.map { ItemAnchor(it, Role.CORNER) }
}

private fun gridAnchors(grid: LocalGrid): List<ItemAnchor> {
    val handles = when (val pitch = grid.pitch) {
        is LocalGrid.Square -> pitch.extent.let { listOf(Point(-it.x, -it.y), Point(it.x, -it.y), it, Point(-it.x, it.y)) }
        is LocalGrid.Polar -> listOf(Angle.ZERO, pitch.sweep, pitch.sweep * 0.5).map { Point(pitch.radius, 0).rotated(-it) }
    }
    return listOf(origin(grid.at)) + handles.map { corner(grid.at + it.rotated(grid.rotation)) }
}

/** What there is to snap to on the shapes of a pad and on its hole. */
private fun PlacedPad.outlineAnchors(): List<ItemAnchor> = pad.stack.shapes.keys.flatMap(::shapeAnchors).distinct() + hole?.let { hole ->
    outline(if (hole.segment.isPoint) Circle(hole.segment.a, hole.width / 2).keyPoints(withCenter = true) else hole.keyPoints())
}.orEmpty()

private fun PlacedPad.shapeAnchors(layer: Layer): List<ItemAnchor> {
    val own = pad.stack.shape(layer)
    return when (own.kind) {
        PadShape.Kind.CIRCLE, PadShape.Kind.OVAL -> when (val shape = shape(layer)) {
            is ThickSegment -> outline(shape.keyPoints())
            is Disc -> outline(shape.circle.keyPoints(withCenter = false))
            else -> emptyList()
        }
        PadShape.Kind.CUSTOM -> area(layer, 0, OUTLINE_ERROR, ErrorSide.INSIDE).takeIf { it.isNotEmpty() }
            ?.outline(0)?.points?.toList().orEmpty().map { ItemAnchor(it, Role.OUTLINE) }
        else -> {
            val x = own.size.x / 2
            val y = own.size.y / 2
            val (dx, dy) = if (own.kind == PadShape.Kind.TRAPEZOID) own.delta / 2 else Point.ZERO
            val corners = listOf(Point(-x - dy, y + dx), Point(x + dy, y - dx), Point(x - dy, -y + dx), Point(-x + dy, -y - dx))
                .map { center(layer) + it.rotated(angle) }
            quadAnchors(corners).drop(1).map { it.copy(role = Role.OUTLINE) }
        }
    }
}

private const val OUTLINE_ERROR = 5_000

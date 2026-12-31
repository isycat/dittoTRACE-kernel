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
import dittotrace.geometry.corners
import dittotrace.geometry.keyPoints
import dittotrace.geometry.outline
import dittotrace.geometry.rotated
import dittotrace.geometry.toList
import dittotrace.model.Layer
import dittotrace.snapping.ItemAnchor
import dittotrace.snapping.ItemAnchor.Companion.centerOf
import dittotrace.snapping.ItemAnchor.Companion.corner
import dittotrace.snapping.ItemAnchor.Companion.end
import dittotrace.snapping.ItemAnchor.Companion.middle
import dittotrace.snapping.ItemAnchor.Companion.origin
import dittotrace.snapping.ItemAnchor.Role
import dittotrace.snapping.anchors
import dittotrace.snapping.linesAnchors
import dittotrace.snapping.outline
import dittotrace.snapping.quadAnchors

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
    is BoardShape -> figure.anchors(near)
    is BoardText -> listOf(origin(at).copy(isTarget = false))
    is AlignmentTarget -> listOf(origin(at))
    is ReferencePoint -> listOf(origin(at))
    is DrillMap -> listOf(origin(offset))
    is LocalGrid -> gridAnchors(this)
    else -> emptyList()
}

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

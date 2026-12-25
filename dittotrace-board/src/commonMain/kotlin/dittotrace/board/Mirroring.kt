package dittotrace.board

import dittotrace.drawing.Figure
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Angle
import dittotrace.geometry.Flip
import dittotrace.geometry.Orientation
import dittotrace.geometry.Segment
import dittotrace.geometry.mirrored
import dittotrace.geometry.normalized
import dittotrace.geometry.reflect
import dittotrace.geometry.reflected

/**
 * This item mirrored in the line of [axis], on the side of the board where it is, with its texts still to be read.
 * Null for what has no mirror image there, such as a footprint. What only names others, such as a group, stays.
 */
fun BoardItem.mirrored(axis: Segment): BoardItem? = when (this) {
    is TrackSegment -> copy(start = axis.reflect(start), end = axis.reflect(end))
    is TrackArc -> copy(start = axis.reflect(start), mid = axis.reflect(mid), end = axis.reflect(end))
    is Via -> copy(at = axis.reflect(at))
    is Pad -> mirrored(axis)
    is Zone -> mirrored(axis)
    is ReferencePoint -> copy(at = axis.reflect(at))
    is Generator -> copy(values = values.mapValues { (_, value) -> value.changed(axis::reflect) { it.mirrored(axis) } })
    is BoardDrawing -> mirrored(axis)
    is Group, is Constraint -> this
    is Footprint -> null
}

private val Segment.isStraight: Boolean get() = a.x == b.x || a.y == b.y

/** Angles of items grow the other way than those between points. */
private fun Angle.reflected(axis: Segment): Angle = Orientation.of(reflected(-Angle.of(axis.b - axis.a))).angle

private fun Pad.mirrored(axis: Segment): Pad = copy(
    at = axis.reflect(at),
    angle = angle.reflected(axis),
    stack = stack.copy(shapes = stack.shapes.mapValues { (_, shape) -> shape.mirrored(Flip.TOP_BOTTOM) }),
)

private fun Zone.mirrored(axis: Segment): Zone = copy(
    outline = outline?.map { it.mirrored(axis) },
    style = style.copy(
        hatch = style.hatch.copy(angle = style.hatch.angle.reflected(axis)),
        thieving = style.thieving.copy(angle = style.thieving.angle.reflected(axis)),
    ),
    fills = fills.mapValues { (_, fill) -> ZoneFill(fill.polygons.mirrored(axis), fill.islands) },
)

/** A text goes on from its place to the other side, so that it stays readable. */
private fun TextFormat.mirrored(axis: Segment): TextFormat {
    val turned = angle.reflected(axis)
    if (turned <= Angle.QUARTER || turned > Angle.QUARTER * THREE) return copy(angle = turned)
    val other = when (horizontal) {
        HorizontalAlign.LEFT -> HorizontalAlign.RIGHT
        HorizontalAlign.RIGHT -> HorizontalAlign.LEFT
        else -> horizontal
    }
    return copy(angle = (turned - Angle.HALF).normalized(), horizontal = other)
}

private const val THREE = 3.0

private fun BoardText.mirrored(axis: Segment): BoardText =
    copy(content = content.copy(format = content.format.mirrored(axis)), at = axis.reflect(at), drawn = null)

/** An upright box keeps its form and only moves. */
private fun BoardTextBox.mirrored(axis: Segment): BoardTextBox {
    val frame = outline
    val format = content.format
    return copy(
        content = content.copy(format = format.copy(angle = format.angle.reflected(axis))),
        outline = if (frame is Figure.Rectangle) {
            val center = Segment(frame.start, frame.end).center
            frame.moved(axis.reflect(center) - center)
        } else {
            frame.mirrored(axis, CURVE_ERROR)
        },
        drawn = null,
    )
}

/** The columns of a table change places; its cells stay readable. */
private fun TableBody.mirrored(axis: Segment): TableBody? {
    if (!axis.isStraight) return null
    val sides = TurnOver(Flip.LEFT_RIGHT, copperLayers = 2)
    val turned = if (axis.a.x ==
        axis.b.x
    ) {
        this
    } else {
        copy(cells = cells.map { it.copy(box = it.box.rotated(axis.a, Angle.HALF) as BoardTextBox) })
    }
    val own = cells.associate { it.box.id to it.box }
    val flipped = turned.flipped(axis.a, sides)
    return flipped.copy(
        cells = flipped.cells.map { cell ->
            val box = cell.box
            val before = own.getValue(box.id)
            val format = box.content.format.copy(isMirrored = before.content.format.isMirrored)
            cell.copy(box = box.copy(layer = before.layer, content = box.content.copy(format = format)))
        },
    )
}

/** What is measured along the board's axes has no mirror image in a slanted line. */
private fun Dimension.mirrored(axis: Segment): Dimension? {
    val kind = when (kind) {
        is Dimension.Aligned -> kind.copy(height = -kind.height)
        is Dimension.Orthogonal -> {
            if (!axis.isStraight) return null
            if (kind.isVertical == (axis.a.x == axis.b.x)) kind.copy(height = -kind.height) else kind
        }
        else -> kind
    }
    return copy(kind = kind, start = axis.reflect(start), end = axis.reflect(end), text = text.mirrored(axis))
}

private fun BoardDrawing.mirrored(axis: Segment): BoardDrawing? = when (this) {
    is BoardShape -> copy(graphic = graphic.mirrored(axis, CURVE_ERROR))
    is BoardText -> mirrored(axis)
    is BoardTextBox -> mirrored(axis)
    is BoardTable -> body.mirrored(axis)?.let { copy(body = it) }
    is GeneratedTable -> body.mirrored(axis)?.let { copy(body = it, columns = columns.reversed()) }
    is Dimension -> mirrored(axis)
    is BoardPicture -> copy(at = axis.reflect(at), rotation = rotation.reflected(axis))
    is LocalGrid -> copy(at = axis.reflect(at), rotation = rotation.reflected(axis))
    is Barcode, is AlignmentTarget, is DrillMap -> null
}

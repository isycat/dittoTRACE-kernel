package dittotrace.board

import dittotrace.drawing.Figure
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Angle
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.geometry.mirrored
import dittotrace.geometry.normalized
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.flipped

/** How a board is turned over: which way, and how many copper layers it has. */
class TurnOver(val flip: Flip, val copperLayers: Int) {
    fun of(layer: Layer): Layer = layer.flipped(copperLayers)

    fun of(layers: LayerSet): LayerSet = layers.flipped(copperLayers)

    fun of(angle: Angle): Angle = (if (flip == Flip.LEFT_RIGHT) Angle.HALF - angle else -angle).normalized()

    /** Texts are read from the other side then, so that they also turn by a half. */
    fun ofText(angle: Angle): Angle = (of(angle) + Angle.HALF).normalized()

    val inPlace: TurnOver get() = TurnOver(Flip.TOP_BOTTOM, copperLayers)
}

/** This item turned over about [center] to the other side of the board. What only names others, such as a group, stays. */
fun BoardItem.flipped(center: Point, turn: TurnOver): BoardItem = when (this) {
    is TrackSegment -> copy(start = start.mirrored(center, turn.flip), end = end.mirrored(center, turn.flip), layer = turn.of(layer))
    is TrackArc -> copy(
        start = start.mirrored(center, turn.flip),
        mid = mid.mirrored(center, turn.flip),
        end = end.mirrored(center, turn.flip),
        layer = turn.of(layer),
    )
    is Via -> flipped(center, turn)
    is Pad -> flipped(center, turn)
    is Zone -> flipped(center, turn)
    is Footprint -> flipped(center, turn)
    is BoardDrawing -> flipped(center, turn)
    is ReferencePoint -> copy(at = at.mirrored(center, turn.flip), layer = turn.of(layer))
    is Generator -> flipped(center, turn)
    is Group, is Constraint -> this
}

private fun Generator.flipped(center: Point, turn: TurnOver): Generator = copy(
    layer = turn.of(layer),
    values = values.mapValues { (name, value) ->
        if (value is Generator.Text && name in Generator.LAYERS) {
            val layer = Layer.ofFileName(value.text)
            if (layer == Layer.UNDEFINED) value else Generator.Text(turn.of(layer).fileName)
        } else {
            value.mirrored(center, turn.flip)
        }
    },
)

private fun Generator.Value.mirrored(center: Point, flip: Flip): Generator.Value = when (this) {
    is Generator.Place -> Generator.Place(at.mirrored(center, flip))
    is Generator.Path -> Generator.Path(line.mirrored(center, flip))
    else -> this
}

private fun Via.flipped(center: Point, turn: TurnOver): Via = copy(
    at = at.mirrored(center, turn.flip),
    stack = stack.flipped(turn),
    first = turn.of(last),
    last = turn.of(first),
    zoneLayers = zoneLayers?.let(turn::of),
)

private fun PadStack.flipped(turn: TurnOver): PadStack = copy(
    shapes = shapes.entries.associate { (layer, shape) ->
        val isSame = mode == PadStack.Mode.SAME || (mode == PadStack.Mode.FRONT_INNER_BACK && layer.isInnerCopper)
        (if (isSame) layer else turn.of(layer)) to shape.mirrored(turn.flip)
    },
    drill = drill?.flipped(turn),
    secondDrill = secondDrill?.flipped(turn),
    thirdDrill = thirdDrill?.flipped(turn),
    front = back,
    back = front,
)

private fun Drill.flipped(turn: TurnOver) = copy(first = turn.of(first), last = turn.of(last))

internal fun PadShape.mirrored(flip: Flip): PadShape = copy(
    offset = offset.mirrored(Point.ZERO, flip),
    delta = delta.mirrored(Point.ZERO, flip),
    chamfered = chamfered.mapTo(HashSet()) { it.mirrored(flip) },
    primitives = primitives.map { it.copy(figure = it.figure.mirrored(Point.ZERO, flip).upright()) },
)

private fun PadShape.Corner.mirrored(flip: Flip): PadShape.Corner = when (this) {
    PadShape.Corner.TOP_LEFT -> if (flip == Flip.LEFT_RIGHT) PadShape.Corner.TOP_RIGHT else PadShape.Corner.BOTTOM_LEFT
    PadShape.Corner.TOP_RIGHT -> if (flip == Flip.LEFT_RIGHT) PadShape.Corner.TOP_LEFT else PadShape.Corner.BOTTOM_RIGHT
    PadShape.Corner.BOTTOM_LEFT -> if (flip == Flip.LEFT_RIGHT) PadShape.Corner.BOTTOM_RIGHT else PadShape.Corner.TOP_LEFT
    PadShape.Corner.BOTTOM_RIGHT -> if (flip == Flip.LEFT_RIGHT) PadShape.Corner.BOTTOM_LEFT else PadShape.Corner.TOP_RIGHT
}

/** The shapes of a pad are drawn before it is turned, so they are mirrored the same way whatever its angle. */
fun Pad.flipped(center: Point, turn: TurnOver): Pad = copy(
    at = at.mirrored(center, turn.flip),
    stack = stack.flipped(turn),
    layers = turn.of(layers),
    angle = (-angle).normalized(),
    zoneLayers = zoneLayers?.let(turn::of),
)

fun Zone.flipped(center: Point, turn: TurnOver): Zone = copy(
    outline = outline?.map { it.mirrored(center, turn.flip) },
    layers = turn.of(layers),
    style = style.copy(
        hatch = style.hatch.copy(angle = turn.of(style.hatch.angle)),
        thieving = style.thieving.copy(angle = turn.of(style.thieving.angle)),
    ),
    hatchOffsets = hatchOffsets.mapKeys { (layer, _) -> turn.of(layer) },
    fills = fills.entries.associate { (layer, fill) ->
        turn.of(layer) to ZoneFill(fill.polygons.mirrored(center, turn.flip), fill.islands)
    },
)

/** A footprint always turns over top to bottom in its own frame; left to right is that and half a turn. */
fun Footprint.flipped(center: Point, turn: TurnOver): Footprint {
    val own = withOwnItemsFlipped(turn)
    val turned = -transform.rotation
    val rotation = if (turn.flip == Flip.LEFT_RIGHT) turned + Angle.HALF else turned
    return own.copy(transform = transform.copy(offset = at.mirrored(center, turn.flip), rotation = rotation.normalized()))
}

/** This footprint on the other side of a board, in the frame it is in: what a footprint on the back is as seen from the front. */
fun Footprint.withOwnItemsFlipped(turn: TurnOver): Footprint {
    val own = turn.inPlace
    return copy(
        layer = own.of(layer),
        fields = fields.map { it.copy(text = it.text.flipped(Point.ZERO, own)) },
        pads = pads.map { it.flipped(Point.ZERO, own) },
        drawings = drawings.map { it.flipped(Point.ZERO, own) },
        points = points.map { it.copy(at = it.at.mirrored(Point.ZERO, own.flip)) },
        zones = zones.map { it.flipped(Point.ZERO, own) },
    )
}

private fun TextFormat.flipped(layer: Layer, turn: TurnOver, turned: Angle = turn.ofText(angle)): TextFormat =
    copy(angle = turned, isMirrored = isMirrored != (layer.isCopper || turn.of(layer) != layer))

private fun StyledText.flipped(layer: Layer, turn: TurnOver) = copy(format = format.flipped(layer, turn))

fun BoardText.flipped(center: Point, turn: TurnOver): BoardText =
    copy(content = content.flipped(layer, turn), at = at.mirrored(center, turn.flip), layer = turn.of(layer), drawn = null)

fun BoardTextBox.flipped(center: Point, turn: TurnOver): BoardTextBox = copy(
    content = content.flipped(layer, turn),
    outline = outline.mirrored(center, turn.flip).upright(),
    layer = turn.of(layer),
    drawn = null,
)

/** The box of a text and the rectangles in pads begin at their lower corner, as files have it. */
private fun Figure.upright(): Figure = if (this is Figure.Rectangle) {
    copy(
        start = Point(minOf(start.x, end.x), minOf(start.y, end.y)),
        end = Point(maxOf(start.x, end.x), maxOf(start.y, end.y)),
    )
} else {
    this
}

internal fun TableBody.flipped(center: Point, turn: TurnOver): TableBody {
    val columns = columnWidths.size
    val turned = cells.map { it.copy(box = it.box.flipped(center, turn)) }.toMutableList()
    for (first in turned.indices step maxOf(columns, 1)) turnRow(turned.subList(first, minOf(first + columns, turned.size)), columns)
    return copy(columnWidths = columnWidths.reversed(), cells = turned)
}

/** Puts the cells of a row of [columns] the other way round, but those that one of them spans as they were. */
private fun turnRow(row: MutableList<BoardTableCell>, columns: Int) {
    val before = row.toList()
    var column = 0
    while (column < before.size) {
        val span = before[column].columnSpan.coerceIn(1, columns - column)
        for (i in column until minOf(column + span, before.size)) {
            val target = columns - 2 * column - span + i
            if (target < row.size) row[target] = before[i]
        }
        column += span
    }
}

private fun Dimension.flipped(center: Point, turn: TurnOver): Dimension = copy(
    kind = when (kind) {
        is Dimension.Aligned -> kind.copy(height = -kind.height)
        is Dimension.Orthogonal -> if (kind.isVertical == (turn.flip == Flip.LEFT_RIGHT)) kind.copy(height = -kind.height) else kind
        else -> kind
    },
    start = start.mirrored(center, turn.flip),
    end = end.mirrored(center, turn.flip),
    text = text.flipped(center, turn).let { flipped ->
        flipped.copy(content = text.content.copy(format = text.content.format.flipped(layer, turn, turn.of(text.content.format.angle))))
    },
)

fun BoardDrawing.flipped(center: Point, turn: TurnOver): BoardDrawing = when (this) {
    is BoardShape -> copy(graphic = graphic.mirrored(center, turn.flip), layer = turn.of(layer))
    is BoardText -> flipped(center, turn)
    is BoardTextBox -> flipped(center, turn)
    is BoardTable -> copy(body = body.flipped(center, turn), layer = turn.of(layer))
    is GeneratedTable -> copy(body = body.flipped(center, turn), columns = columns.reversed(), layer = turn.of(layer))
    is Dimension -> flipped(center, turn)
    is BoardPicture -> copy(at = at.mirrored(center, turn.flip), layer = turn.of(layer))
    is Barcode -> copy(at = at.mirrored(center, turn.flip), angle = turn.ofText(angle), layer = turn.of(layer))
    is AlignmentTarget -> copy(at = at.mirrored(center, turn.flip), layer = turn.of(layer))
    is DrillMap -> copy(layer = turn.of(layer))
    is LocalGrid -> copy(at = at.mirrored(center, turn.flip), rotation = turn.of(rotation))
}

package dittotrace.board.editing

import dittotrace.board.Barcode
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.Dimension
import dittotrace.board.Drill
import dittotrace.board.FootprintField
import dittotrace.board.Nets
import dittotrace.board.Track
import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.relayered
import dittotrace.drawing.Fill
import dittotrace.geometry.Point
import dittotrace.model.Layer

internal fun BoardItem.withLayer(new: Layer): BoardItem {
    val moved = checkNotNull(relayered { new })
    return if (moved is BoardShape && !new.isCopper) moved.copy(net = Nets.NONE) else moved
}

internal fun Track.withWidth(width: Int): Track = when (this) {
    is TrackSegment -> copy(width = width)
    is TrackArc -> copy(width = width)
}

internal fun Track.withMask(hasOpening: Boolean, margin: Int?): Track = when (this) {
    is TrackSegment -> copy(hasMaskOpening = hasOpening, maskMargin = margin)
    is TrackArc -> copy(hasMaskOpening = hasOpening, maskMargin = margin)
}

internal fun BoardShape.withFill(kind: Fill.Kind): BoardShape = copy(graphic = graphic.copy(fill = graphic.fill.copy(kind = kind)))

internal fun Dimension.withArrows(pointOut: Boolean): Dimension = when (val kind = kind) {
    is Dimension.Aligned -> copy(kind = kind.copy(arrowsPointOut = pointOut))
    is Dimension.Orthogonal -> copy(kind = kind.copy(arrowsPointOut = pointOut))
    else -> this
}

internal fun Via.withDrill(size: Int): Via =
    copy(stack = stack.copy(drill = (stack.drill ?: Drill(Point.ZERO)).copy(size = Point(size, size))))

/** This with another width or height. Codes that are square stay so. */
internal fun Barcode.withSize(width: Int = size.x, height: Int = size.y): Barcode = when {
    kind != Barcode.Kind.QR && kind != Barcode.Kind.MICRO_QR && kind != Barcode.Kind.DATA_MATRIX -> copy(size = Point(width, height))
    width != size.x -> copy(size = Point(width, width))
    else -> copy(size = Point(height, height))
}

/** The text of [bearer], which is one or is a field. */
internal fun textOf(bearer: Any): BoardText = (bearer as? FootprintField)?.text ?: bearer as BoardText

internal fun withText(bearer: Any, change: (BoardText) -> BoardText): Any = when (bearer) {
    is FootprintField -> bearer.copy(text = change(bearer.text))
    else -> change(bearer as BoardText)
}

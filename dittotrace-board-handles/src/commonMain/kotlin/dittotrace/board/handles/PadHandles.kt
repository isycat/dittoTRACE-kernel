package dittotrace.board.handles

import dittotrace.board.BoardItem
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PlacedPad
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Transform
import dittotrace.geometry.rotated
import dittotrace.handles.Handle
import dittotrace.handles.HandleId
import dittotrace.handles.ItemHandles
import dittotrace.handles.TurnedBox
import dittotrace.handles.handles
import dittotrace.model.Layer

/**
 * The handles of the copper that this pad has on [layer]: the right end of a circle, or the four corners. [transform] is the place of its
 * footprint, whose own scale has to be 1. Null for a shape that is drawn.
 */
fun Pad.handles(layer: Layer, transform: Transform = Transform()): ItemHandles<BoardItem>? = when (stack.shape(layer).kind) {
    PadShape.Kind.CUSTOM -> null
    PadShape.Kind.CIRCLE -> RoundPadHandles(this, layer, transform)
    else -> PadHandles(this, layer, transform)
}

private fun Pad.with(layer: Layer, change: (PadShape) -> PadShape): Pad =
    copy(stack = stack.copy(shapes = stack.shapes + (stack.shapeLayer(layer) to change(stack.shape(layer)))))

private class RoundPadHandles(private val pad: Pad, private val layer: Layer, transform: Transform) : ItemHandles<BoardItem> {
    private val center = PlacedPad(pad, transform).center(layer)

    override val all: List<Handle>
        get() = listOf(Handle(HandleId(0), Point(center.x + pad.stack.shape(layer).size.x / 2, center.y)))

    override fun moved(id: HandleId, to: Point): BoardItem {
        val size = maxOf(LEAST_SIDE, 2 * (to - center).length)
        return pad.with(layer) { it.copy(size = Point(size, size)) }
    }

    override fun shifted(ids: Set<HandleId>, way: Point): BoardItem = if (ids.isEmpty()) pad else moved(HandleId(0), all[0].at + way)
}

private class PadHandles(private val pad: Pad, private val layer: Layer, private val transform: Transform) : ItemHandles<BoardItem> {
    private val placed = PlacedPad(pad, transform)
    private val shape = pad.stack.shape(layer)
    private val frame =
        TurnedBox(Box.ofCenter(placed.center(layer), shape.size.x.toLong(), shape.size.y.toLong()), LEAST_SIDE, placed.angle)

    override val all: List<Handle> get() = frame.corners.mapIndexed { i, at -> Handle(HandleId(i), at) }

    override fun moved(id: HandleId, to: Point): BoardItem {
        val hole = pad.stack.drill?.size?.takeIf { it.x > 0 && it.y > 0 } ?: return with(frame.withCorner(id.index, to, Point.ZERO))
        // The copper stays around the hole.
        val at = frame.upright(placed.at)
        val corner = frame.upright(to)
        val sides = TurnedBox.sidesAt(id.index)
        val room = Point(hole.x / 2 + LEAST_SIDE, hole.y / 2 + LEAST_SIDE)
        val x = if (TurnedBox.LEFT in sides) minOf(corner.x, at.x - room.x) else maxOf(corner.x, at.x + room.x)
        val y = if (TurnedBox.TOP in sides) minOf(corner.y, at.y - room.y) else maxOf(corner.y, at.y + room.y)
        return with(frame.withCorner(id.index, frame.placed(Point(x, y)), Point.ZERO))
    }

    /** The pad with its copper in [new]. One with a hole or with copper beside its place stays where it is, others move with the copper. */
    private fun with(new: TurnedBox): Pad {
        val size = Point(new.box.width.toInt(), new.box.height.toInt())
        val staysPut = shape.offset != Point.ZERO || pad.stack.drill?.size?.let { it.x > 0 && it.y > 0 } == true
        return if (staysPut) {
            pad.with(layer) { it.copy(size = size, offset = (new.center - placed.at).rotated(Point.ZERO, -placed.angle)) }
        } else {
            pad.with(layer) { it.copy(size = size) }.copy(at = transform.undo(new.center))
        }
    }

    override fun shifted(ids: Set<HandleId>, way: Point): BoardItem = with(frame.shifted(ids, way, Point.ZERO))
}

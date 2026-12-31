package dittotrace.board.editing

import dittotrace.board.BoardDrawing
import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.PadPrimitive
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.PlacedPad
import dittotrace.board.moved
import dittotrace.board.rotated
import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.drawing.addTo
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Transform
import dittotrace.geometry.intersect
import dittotrace.geometry.nearestPoint
import dittotrace.geometry.subtract
import dittotrace.geometry.unite
import dittotrace.model.Layer
import dittotrace.model.Uuid
import kotlin.random.Random

/** How far off the straight lines are that take the place of a curve. */
private const val PAD_ERROR = 5000

/**
 * This footprint with the copper of the pad [index] as shapes that can be drawn on. The pad itself is only the circle or rectangle in
 * their middle until [withPadRecombined] takes them back.
 */
fun Footprint.withPadExploded(index: Int, random: Random): Footprint {
    val pad = pads[index]
    val shapes = LinkedHashMap<Layer, PadShape>()
    val drawn = ArrayList<BoardDrawing>()
    for ((key, shape) in pad.stack.shapes) {
        if (shape.kind == PadShape.Kind.CIRCLE || shape.kind == PadShape.Kind.RECTANGLE) {
            shapes[key] = shape
            continue
        }
        val custom = if (shape.kind == PadShape.Kind.CUSTOM) shape else pad.asCustom(key)
        val (guides, copper) = custom.primitives.partition { it.isGuide }
        val middle = PlacedPad(pad, Transform()).center(key)
        copper.mapTo(drawn) { part ->
            val fill = if (part.isFilled) Fill(Fill.Kind.OUTLINE) else Fill()
            val drawing = BoardShape(Uuid.random(random), Graphic(part.figure, Stroke(part.width), fill), pad.drawnLayer(key))
            drawing.rotated(Point.ZERO, pad.angle).moved(middle) as BoardShape
        }
        shapes[key] = custom.copy(kind = custom.anchor, primitives = guides)
    }
    return withPad(index, pad.copy(stack = pad.stack.copy(shapes = shapes))).copy(drawings = drawings + drawn)
}

/**
 * This footprint with the shapes that touch the copper of the pad [index] taken into it, and the ids of those. Where the pad was taken
 * apart and nothing was changed since, it becomes what it was in [original].
 */
fun Footprint.withPadRecombined(index: Int, original: PadStack? = null): Pair<Footprint, List<Uuid>> {
    var pad = pads[index]
    val taken = LinkedHashSet<Uuid>()
    for (key in pad.stack.shapes.keys) {
        val layer = pad.drawnLayer(key)
        val near = drawings.filterIsInstance<BoardShape>().filter { it.layer == layer && it.id !in taken }
        val before = original?.shapes?.get(key)
        val body = before?.let { near.singleBody(pad.with(key, it).area(key)) }
        if (body != null) {
            pad = pad.with(key, before)
            taken += body.id
            continue
        }
        val area = pad.area(key)
        val added = ArrayList<BoardShape>()
        var left = near.map { it to it.area() }
        while (true) {
            val (shape, more) = left.firstOrNull { (_, other) -> area.touches(other) } ?: break
            added += shape
            area.unite(more)
            // In a pad that is the same on all layers the same shape on another layer says nothing new.
            val twins = if (pad.stack.mode ==
                PadStack.Mode.SAME
            ) {
                drawings.filter { it is BoardShape && it.isTwinOf(shape) }
            } else {
                emptyList()
            }
            taken += shape.id
            twins.mapTo(taken) { it.id }
            left = left.filter { it.first.id !in taken }
        }
        if (added.isNotEmpty()) pad = pad.withParts(key, added)
    }
    if (taken.isEmpty()) return this to emptyList()
    val rest = groups.map { group -> group.copy(members = group.members.filter { it !in taken }) }
    return withPad(index, pad).copy(drawings = drawings.filter { it.id !in taken }, groups = rest) to taken.toList()
}

private fun Footprint.withPad(index: Int, pad: Pad): Footprint = copy(pads = pads.mapIndexed { i, old -> if (i == index) pad else old })

private fun Pad.with(layer: Layer, shape: PadShape): Pad = copy(stack = stack.copy(shapes = stack.shapes + (layer to shape)))

private fun Pad.area(layer: Layer): PolygonSet = PlacedPad(this, Transform()).area(layer, 0, PAD_ERROR, ErrorSide.INSIDE)

private fun BoardShape.area() = PolygonSet().also { graphic.addTo(it, 0, PAD_ERROR, ErrorSide.INSIDE) }

private fun PolygonSet.touches(other: PolygonSet): Boolean =
    box.intersects(other.box) && other.copy().also { it.intersect(this) }.isNotEmpty()

/** Where the shape of the pad for [key] is drawn. */
private fun Pad.drawnLayer(key: Layer): Layer =
    if (stack.mode != PadStack.Mode.SAME || key in layers) key else layers.copper.firstOrNull() ?: layers.firstOrNull() ?: key

/** The shape on [layer] as a circle with all of its outline drawn on it. */
private fun Pad.asCustom(layer: Layer): PadShape {
    val own = stack.shape(layer)
    val middle = PlacedPad(this, Transform()).center(layer)
    val outline = area(layer).moved(-middle).rotated(-angle, Point.ZERO).polygons.first().outline
    val radius = (outline.nearestPoint(Point.ZERO)).length
    val body = PadPrimitive(Figure.Polygon(outline), isFilled = true)
    return own.copy(
        kind = PadShape.Kind.CUSTOM,
        anchor = PadShape.Kind.CIRCLE,
        size = Point(radius * 2, radius * 2),
        primitives = own.primitives.filter { it.isGuide } + body,
    )
}

private fun Pad.withParts(layer: Layer, added: List<BoardShape>): Pad {
    val own = stack.shape(layer)
    val custom = when (own.kind) {
        PadShape.Kind.CUSTOM -> own
        PadShape.Kind.CIRCLE, PadShape.Kind.RECTANGLE -> own.copy(kind = PadShape.Kind.CUSTOM, anchor = own.kind)
        else -> asCustom(layer)
    }
    val middle = PlacedPad(this, Transform()).center(layer)
    val parts = added.map { shape ->
        val drawn = shape.moved(-middle).rotated(Point.ZERO, -angle) as BoardShape
        PadPrimitive(drawn.figure, drawn.graphic.stroke.width, isFilled = drawn.graphic.fill.kind != Fill.Kind.NONE)
    }
    return with(layer, custom.copy(primitives = custom.primitives + parts))
}

/** The only one of these shapes that touches [body], where it is a polygon that covers the same. */
private fun List<BoardShape>.singleBody(body: PolygonSet): BoardShape? {
    val shape = filter { body.touches(it.area()) }.singleOrNull()?.takeIf { it.figure is Figure.Polygon } ?: return null
    val area = shape.area()
    val outline = body.polygons.singleOrNull()?.outline ?: return null
    if (area.polygons.size != 1) return null
    val more = area.copy().also { it.subtract(body) }
    val less = body.copy().also { it.subtract(area) }
    // A unit or so along all of the outline may be lost in rounding.
    return shape.takeIf { more.area + less.area <= 2.0 * outline.length }
}

private fun BoardShape.isTwinOf(other: BoardShape): Boolean = layer.isCopper && id != other.id && graphic == other.graphic

package dittotrace.board.lengths

import dittotrace.board.CURVE_ERROR
import dittotrace.board.Pad
import dittotrace.board.PlacedPad
import dittotrace.board.Via
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.view.BoardView
import dittotrace.board.view.PadItem
import dittotrace.geometry.Arc
import dittotrace.geometry.Box
import dittotrace.geometry.BoxTree
import dittotrace.geometry.Circle
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.add
import dittotrace.geometry.arcIndex
import dittotrace.geometry.crossings
import dittotrace.geometry.distanceTo
import dittotrace.geometry.first
import dittotrace.geometry.last
import dittotrace.geometry.reversed
import dittotrace.geometry.slice
import dittotrace.geometry.squaredDistanceTo
import dittotrace.geometry.toList
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.copperStack

/** Makes one way of parts that were drawn one by one. */
internal class RouteJoiner(
    parts: List<RoutePart>,
    private val connectivity: Connectivity,
    private val view: BoardView,
    private val error: Int,
) {
    private class Piece(var line: Polyline, val layer: Layer) {
        var isTaken = false
    }

    private val pads = parts.filterIsInstance<RoutePart.Landing>()
    private val vias = parts.filterIsInstance<RoutePart.Passage>()
    private val pieces = parts.filterIsInstance<RoutePart.Tracks>().map { Piece(it.line, it.layer) }
    private val at = HashMap<Point, MutableSet<Piece>>().also { map ->
        for (piece in pieces) for (end in listOf(piece.line.first(), piece.line.last())) map.getOrPut(end) { LinkedHashSet() } += piece
    }
    private val radii = vias.map { part -> part.via.stack.shapes.keys.maxOf { part.via.width(it) } / 2 }
    private val viaTree = BoxTree.of(vias.indices.map { i -> Box.ofCenter(vias[i].via.at, 2L * radii[i], 2L * radii[i]) })

    fun joined(): List<RoutePart> {
        val passages = shortened()
        val lines = merged()
        for (piece in lines) {
            leadIntoVias(piece)
            leadIntoPads(piece)
        }
        return pads + passages + lines.map { RoutePart.Tracks(it.line, it.layer) }
    }

    /** Each via from the topmost to the lowest layer where something is joined to it. */
    private fun shortened(): List<RoutePart.Passage> {
        val layers = Array(vias.size) { LayerSet.NONE }
        for ((end, ending) in at) {
            viaTree.forEach(Box.ofCorners(end, end)) { i ->
                val via = vias[i].via
                for (piece in ending) if (end == via.at || isInVia(end, via, piece.layer)) layers[i] += piece.layer
            }
        }
        return vias.mapIndexed { i, part ->
            val pad = part.key?.let(connectivity::joinedTo)?.firstNotNullOfOrNull { view[it] as? PadItem }
            val joined = (if (pad == null) layers[i] else layers[i] + pad.side).copperStack()
            RoutePart.Passage(part.via, joined.firstOrNull() ?: part.via.first, joined.lastOrNull() ?: part.via.first, part.key)
        }
    }

    /** The layer where a part stands on its pad. */
    private val PadItem.side: Layer get() {
        val isDrilled = item.kind == Pad.Kind.PLATED_HOLE || item.kind == Pad.Kind.HOLE
        return if (isDrilled) footprint?.layer ?: Layer.FRONT_COPPER else item.layers.copperStack().firstOrNull() ?: Layer.FRONT_COPPER
    }

    private fun isInVia(p: Point, via: Via, layer: Layer): Boolean {
        val radius = (via.width(layer) / 2).toLong()
        return (p - via.at).squaredLength <= radius * radius
    }

    private fun merged(): List<Piece> {
        val merged = ArrayList<Piece>()
        for (piece in pieces) {
            if (piece.isTaken) continue
            piece.isTaken = true
            do {
                val isLonger = joinBefore(piece) or joinAfter(piece)
            } while (isLonger)
            merged += piece
        }
        return merged
    }

    private fun joinBefore(piece: Piece): Boolean {
        val before = next(piece, piece.line.first()) ?: return false
        val line = if (before.line.first() == piece.line.first()) before.line.reversed() else before.line.copy()
        piece.line = line.also { it.add(piece.line) }
        return true
    }

    private fun joinAfter(piece: Piece): Boolean {
        val after = next(piece, piece.line.last()) ?: return false
        val line = if (after.line.first() == piece.line.last()) after.line else after.line.reversed()
        piece.line = piece.line.copy().also { it.add(line) }
        return true
    }

    /** What goes on from [end] of [piece], where it is the only one that does. */
    private fun next(piece: Piece, end: Point): Piece? {
        val there = at[end].orEmpty().filter { it.layer == piece.layer }
        return if (there.size == 2) there.find { !it.isTaken }?.also { it.isTaken = true } else null
    }

    private fun leadIntoVias(piece: Piece) {
        val touched = HashSet<Int>()
        for (end in listOf(piece.line.first(), piece.line.last())) viaTree.forEach(Box.ofCorners(end, end)) { touched += it }
        for (i in touched.sorted()) piece.line = piece.line.ledInto(vias[i].via, piece.layer)
    }

    private fun leadIntoPads(piece: Piece) {
        for (part in pads) {
            val middle = part.pad.at
            if (piece.line.first() != middle && piece.line.last() != middle) continue
            val hasRing = part.key?.let { connectivity.hasRing(it, piece.layer) } ?: (piece.layer in part.pad.pad.layers)
            if (hasRing) piece.line = piece.line.ledInto(part.pad, piece.layer, error)
        }
    }
}

/** This line on [layer] with what of it is in the [via] made straight. */
fun Polyline.ledInto(via: Via, layer: Layer): Polyline {
    val circle = Circle(via.at, via.width(layer) / 2)
    val limit = circle.radius.toLong() * circle.radius
    return ledInto(via.at, { (it - via.at).squaredLength <= limit }) { line, outside, within ->
        val crossings = circle.crossings(Segment(line[outside], line[within]))
        crossings.toList().minByOrNull { it.squaredDistanceTo(line[outside]) }
    }
}

/** This line on [layer] with what of it is in the [pad] made straight. */
fun Polyline.ledInto(pad: PlacedPad, layer: Layer, error: Int = CURVE_ERROR): Polyline {
    if (first() != pad.at && last() != pad.at) return this
    val area = pad.area(layer, 0, error, ErrorSide.INSIDE)
    return ledInto(pad.at, { area.contains(it, 0) }) { line, outside, within ->
        val inside = line[within]
        val arc = line.arcIndex(outside).takeIf { it >= 0 && it == line.arcIndex(within) }
        area.edgeCrossings(line[outside], inside, arc?.let(line.arcs::get)).minByOrNull { it.squaredDistanceTo(inside) }
    }
}

/** Where the way from [from] to [to], along [arc] where there is one, goes through the edge. */
private fun PolygonSet.edgeCrossings(from: Point, to: Point, arc: Arc?): List<Point> = polygons.flatMap { polygon ->
    val onArc = arc?.let {
        val edge = polygon.outline
        (0 until edge.segmentCount).flatMap { i ->
            val side = edge.segment(i)
            arc.lineCrossings(side).toList().filter { side.distanceTo(it) <= 1 }
        }
    }.orEmpty()
    onArc.ifEmpty { polygon.outline.crossings(Segment(from, to)).map { it.at } }
}

/** This line with a straight way from [middle] to where it leaves for good what is around that. [crossing] tells where it leaves. */
private inline fun Polyline.ledInto(middle: Point, isInside: (Point) -> Boolean, crossing: (Polyline, Int, Int) -> Point?): Polyline {
    val isAtStart = isInside(first())
    if (!isAtStart && !isInside(last())) return this
    val order = if (isAtStart) 1 until size else size - 2 downTo 0
    val outside = order.firstOrNull { !isInside(this[it]) } ?: return this
    val at = crossing(this, outside, outside - order.step)
    val led = Polyline()
    if (isAtStart) {
        led.add(middle)
        at?.let(led::add)
        led.add(slice(outside))
    } else {
        led.add(slice(0, outside))
        at?.let(led::add)
        led.add(middle)
    }
    return led
}

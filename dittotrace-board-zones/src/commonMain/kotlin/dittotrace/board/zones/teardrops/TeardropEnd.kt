package dittotrace.board.zones.teardrops

import dittotrace.board.PadShape
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Segment
import dittotrace.geometry.addCircle
import dittotrace.geometry.crossings
import dittotrace.geometry.rounded
import dittotrace.geometry.toReal
import dittotrace.maths.rounded
import dittotrace.model.Layer
import kotlin.math.min

private const val LEAST_SEGMENTS = 16

/** What a teardrop leads to: a pad, a via or a wider track, whose copper on [layer] is about [at]. */
internal class TeardropEnd(val item: PlacedItem, val at: Point, private val layer: Layer, private val maxError: Int) {
    private val pad = (item as? PadItem)?.placed

    /** The shape and the size of a pad that is not round. */
    val shape: PadShape? = pad?.pad?.stack?.shape(layer)?.takeUnless { shape ->
        shape.kind == PadShape.Kind.CIRCLE || (shape.kind == PadShape.Kind.OVAL && pad.size(layer).let { it.x == it.y })
    }
    val isRound: Boolean get() = shape == null
    val size: Point = pad?.size(layer) ?: Point.ZERO

    val width: Int = when (item) {
        is ViaItem -> item.item.width(layer)
        is TrackItem -> item.item.width
        else -> min(size.x, size.y)
    }

    /** The copper, inside of its curves. */
    val area: PolygonSet by lazy(LazyThreadSafetyMode.NONE) {
        if (pad == null || isRound) {
            PolygonSet().also { it.addCircle(at, width / 2, maxError, ErrorSide.INSIDE, LEAST_SEGMENTS) }
        } else {
            pad.area(layer, 0, maxError, ErrorSide.INSIDE)
        }
    }

    /** Whether [p] is on the item, on any layer. */
    fun covers(p: Point): Boolean = item.covers(p)

    /** Whether [p] is on the copper of a pad here. */
    fun coversHere(p: Point): Boolean = if (pad == null) item.covers(p) else pad.covers(p, 0, layer)

    /** Where the sides of the copper cross [line]. */
    fun crossings(line: Segment): List<Point> = area.polygons.flatMap { it.contours }.flatMap { it.crossings(line) }.map { it.at }

    /** How long the way of the line from [a] to [b] is through the piece of the copper with [inside] on it; null where that is not known. */
    fun chord(a: Point, b: Point, inside: Point): Int? {
        val way = (b - a).toReal()
        val length = way.length
        if (length == 0.0) return null
        val step = way / length
        val box = area.box
        val reach = (Point(box.width.toInt(), box.height.toInt()).toReal().length + length).rounded()
        val middle = (a + b) / 2
        val from = middle - (step * reach.toDouble()).rounded()
        val to = middle + (step * reach.toDouble()).rounded()
        val places = crossings(Segment(from, to)).map { (it - from).toReal().dot(step) }.sorted()
        val own = (inside - from).toReal().dot(step)
        for ((first, second) in places.zipWithNext()) {
            val between = from + (step * ((first + second) / 2)).rounded()
            if (own in first..second && area.contains(between)) return (second - first).rounded()
        }
        return null
    }
}

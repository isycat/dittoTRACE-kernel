package dittotrace.board.view

import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.NetItem
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.PlacedPad
import dittotrace.board.Track
import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.ZoneStyle
import dittotrace.board.box
import dittotrace.board.hole
import dittotrace.board.ring
import dittotrace.board.shape
import dittotrace.board.widestHole
import dittotrace.drawing.covers
import dittotrace.drawing.isIn
import dittotrace.geometry.Arc
import dittotrace.geometry.Box
import dittotrace.geometry.BoxIndex
import dittotrace.geometry.CompoundShape
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Rectangle
import dittotrace.geometry.Segment
import dittotrace.geometry.Shape
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.addArc
import dittotrace.geometry.addCircle
import dittotrace.geometry.addOval
import dittotrace.geometry.collides
import dittotrace.geometry.cornerNear
import dittotrace.geometry.crosses
import dittotrace.geometry.hatchLines
import dittotrace.geometry.inflate
import dittotrace.geometry.picks
import dittotrace.geometry.sideNear
import dittotrace.model.Layer
import dittotrace.model.LayerSet

/** Something on a board where it is on the board, alone or as a part of the footprint [parent]. */
sealed class PlacedItem(val key: ItemKey, val parent: FootprintItem?) {
    val footprint: Footprint? get() = parent?.item

    /** The item. Its place is that on the board, but for a pad, which [PadItem.placed] places. */
    abstract val item: BoardItem

    abstract val layers: LayerSet

    abstract val box: Box

    val net: Int get() = (item as? NetItem)?.net ?: Nets.NONE

    /** The hole as it is after plating or as drilled, whichever the item gives; null where there is none. */
    open val hole: ThickSegment? get() = null

    /** The hole as wide as the widest that is drilled or milled from either side. */
    open val widestHole: ThickSegment? get() = hole

    /** What the item covers on [layer], one of its [layers]; null where that is nothing. */
    abstract fun shape(layer: Layer): Shape?

    /** Adds what the item covers on [layer] to [target], grown by [clearance] and off by [error] at most on the side [side]. */
    abstract fun addTo(target: PolygonSet, layer: Layer, clearance: Int, error: Int, side: ErrorSide)

    /** Whether [p] is on the item or not further than [accuracy] from it. */
    abstract fun covers(p: Point, accuracy: Int = 0): Boolean

    /** Whether the item touches [area], or with [whole] is all in it. */
    open fun isIn(area: Box, whole: Boolean, accuracy: Int = 0): Boolean {
        val reach = area.inflated(accuracy)
        if (whole) return box in reach
        val rectangle = Rectangle(reach.origin, Point(reach.width.toInt(), reach.height.toInt()))
        return box.intersects(reach) && shapes().any { it.collides(rectangle, 0, null) }
    }

    /** Whether a selection line picks the item: one that is closed can be asked for [whole] items only. */
    open fun isPickedBy(line: Polyline, whole: Boolean): Boolean = line.picks(CompoundShape(shapes()), whole)

    /** What the item covers on all of its layers, each shape once. */
    protected open fun shapes(): List<Shape> = listOfNotNull(layers.firstOrNull()?.let(::shape))
}

/** A track, straight or an arc. */
class TrackItem(key: ItemKey, override val item: Track) : PlacedItem(key, null) {
    private val shape: Shape = item.shape()

    override val layers: LayerSet = item.layers
    override val box: Box get() = shape.box

    override fun shape(layer: Layer): Shape = shape

    override fun addTo(target: PolygonSet, layer: Layer, clearance: Int, error: Int, side: ErrorSide) {
        val width = item.width + 2 * clearance
        when (item) {
            is TrackSegment -> target.addOval(item.start, item.end, width, error, side)
            is TrackArc -> target.addArc(Arc(item.start, item.mid, item.end, width), error, side)
        }
    }

    override fun covers(p: Point, accuracy: Int): Boolean = shape.collides(p, accuracy)

    override fun isIn(area: Box, whole: Boolean, accuracy: Int): Boolean = if (whole &&
        item is TrackSegment
    ) {
        area.inflated(accuracy).let { item.start in it && item.end in it }
    } else {
        super.isIn(area, whole, accuracy)
    }
}

class ViaItem(key: ItemKey, override val item: Via, override val layers: LayerSet = item.layers) : PlacedItem(key, null) {
    override val box: Box = item.box
    override val hole: ThickSegment = item.hole
    override val widestHole: ThickSegment = item.widestHole

    override fun shape(layer: Layer): Shape = item.ring(layer)

    override fun addTo(target: PolygonSet, layer: Layer, clearance: Int, error: Int, side: ErrorSide) =
        target.addCircle(item.at, item.width(layer) / 2 + clearance, error, side)

    override fun covers(p: Point, accuracy: Int): Boolean = item.stack.shapes.keys.any { layer ->
        val reach = (item.width(layer) / 2 + accuracy).toLong()
        (p - item.at).squaredLength <= reach * reach
    }

    override fun shapes(): List<Shape> = item.stack.shapes.keys.map(item::ring)
}

/** A pad, of a footprint or by itself where a footprint is edited. */
class PadItem(key: ItemKey, parent: FootprintItem?, val placed: PlacedPad) : PlacedItem(key, parent) {
    override val item: Pad get() = placed.pad
    override val layers: LayerSet = item.layers
    override val box: Box get() = placed.box
    override val hole: ThickSegment? get() = placed.hole
    override val widestHole: ThickSegment? get() = placed.widestHole

    override fun shape(layer: Layer): Shape = placed.shape(layer)

    override fun addTo(target: PolygonSet, layer: Layer, clearance: Int, error: Int, side: ErrorSide) =
        target.add(placed.area(layer, clearance, error, side))

    override fun covers(p: Point, accuracy: Int): Boolean = placed.covers(p, accuracy)

    override fun shapes(): List<Shape> = item.stack.shapes.keys.map(placed::shape) + listOfNotNull(hole)
}

/** A zone. Its shape is its fill; it is picked by its outline. */
class ZoneItem(key: ItemKey, override val item: Zone, parent: FootprintItem? = null) : PlacedItem(key, parent) {
    override val layers: LayerSet = item.layers
    override val box: Box = item.outline?.outline?.box ?: Box.EMPTY

    val outline: PolygonSet = item.outline?.let { PolygonSet(mutableListOf(it)) } ?: PolygonSet()

    /** The slanted lines that show where the zone is: along its outline, or all over it. */
    val hatchLines: List<Segment> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val step = item.style.edgePitch
        val slopes = when {
            item.teardrop != null -> TEARDROP_SLOPES
            layers.first().id and 1 == 1 -> RISING
            else -> FALLING
        }
        when {
            step == 0 || item.style.edge == ZoneStyle.Edge.PLAIN || item.outline == null -> emptyList()
            item.style.edge == ZoneStyle.Edge.FULLY_HATCHED -> outline.hatchLines(slopes, 2 * step)
            else -> outline.hatchLines(slopes, step, step)
        }
    }

    override fun shape(layer: Layer): Shape? = item.fills[layer]?.polygons

    override fun addTo(target: PolygonSet, layer: Layer, clearance: Int, error: Int, side: ErrorSide) {
        val fill = item.fills[layer]?.polygons ?: return
        target.add(if (clearance == 0) fill else fill.grown(clearance, error, side))
    }

    override fun covers(p: Point, accuracy: Int): Boolean {
        val reach = maxOf(accuracy, LEAST_REACH)
        return outline.cornerNear(p, 2 * reach) != null || outline.sideNear(p, reach) != null
    }

    override fun isIn(area: Box, whole: Boolean, accuracy: Int): Boolean {
        val reach = area.inflated(accuracy)
        if (whole) return box in reach
        return box.intersects(reach) && outline.polygons.any { polygon ->
            polygon.contours.any { line -> (0 until line.segmentCount).any { reach.meets(line.segment(it)) } }
        }
    }

    override fun isPickedBy(line: Polyline, whole: Boolean): Boolean {
        val sides = outline.polygons.flatMap { polygon -> polygon.contours.flatMap { c -> (0 until c.segmentCount).map(c::segment) } }
        if (whole && line.isClosed) return sides.isNotEmpty() && line.contains(sides.first().a) && sides.none(line::crosses)
        return sides.any { (line.isClosed && line.contains(it.a)) || line.crosses(it) }
    }

    private companion object {
        const val LEAST_REACH = 100_000
        val RISING = listOf(1.0)
        val FALLING = listOf(-1.0)
        val TEARDROP_SLOPES = listOf(0.7, -0.7)
    }
}

/** Anything whose [form] is the same on all of its layers. */
class DrawnItem(key: ItemKey, override val item: BoardItem, val form: Form, parent: FootprintItem? = null, val isVisible: Boolean = true) :
    PlacedItem(key, parent) {
    override val layers: LayerSet = item.layers
    override val box: Box get() = form.box

    override fun shape(layer: Layer): Shape = form.shape

    override fun addTo(target: PolygonSet, layer: Layer, clearance: Int, error: Int, side: ErrorSide) =
        form.addTo(target, clearance, error, side)

    override fun covers(p: Point, accuracy: Int): Boolean = when (form) {
        is GraphicForm -> box.inflated(maxOf(0, accuracy)).contains(p) && form.graphic.covers(p, accuracy, FINE_ERROR)
        is TextForm -> form.covers(p, accuracy)
        is DimensionForm -> form.covers(p, accuracy)
        is CrossForm -> form.lines.any { it.distanceTo(p) <= accuracy } || p in box.inflated(accuracy)
        else -> p in box.inflated(accuracy)
    }

    override fun isIn(area: Box, whole: Boolean, accuracy: Int): Boolean = when (form) {
        is GraphicForm -> form.graphic.isIn(area, whole, accuracy, FINE_ERROR)
        is BarcodeForm, is DimensionForm -> super.isIn(area, whole, accuracy)
        else -> area.inflated(accuracy).let { if (whole) box in it else box.intersects(it) }
    }

    /** A text is picked as the block of its lines. */
    override fun shapes(): List<Shape> = if (form is TextForm) listOf(form.block()) else listOf(form.shape)
}

/** A footprint as a whole. */
class FootprintItem(key: ItemKey, override val item: Footprint, val form: FootprintForm) : PlacedItem(key, null) {
    /** Its pads, texts, drawings, zones and points, each on its own. */
    val parts: List<PlacedItem> = buildList {
        val placed = form.placed
        placed.pads.forEachIndexed { i, pad -> add(PadItem(part(ItemKey.Part.PAD, i), this@FootprintItem, pad)) }
        placed.fields.forEachIndexed { i, text ->
            add(DrawnItem(part(ItemKey.Part.FIELD, i), text, form.fields[i], this@FootprintItem, item.fields[i].isVisible))
        }
        placed.drawings.forEachIndexed { i, drawing ->
            form.drawings[i]?.let { add(DrawnItem(part(ItemKey.Part.DRAWING, i), drawing, it, this@FootprintItem)) }
        }
        placed.zones.forEachIndexed { i, zone -> add(ZoneItem(part(ItemKey.Part.ZONE, i), zone, this@FootprintItem)) }
        placed.points.forEachIndexed { i, point -> add(DrawnItem(part(ItemKey.Part.POINT, i), point, formOf(point), this@FootprintItem)) }
    }

    val pads: List<PadItem> get() = parts.subList(0, item.pads.size).map { it as PadItem }

    /** Finds the parts of a large footprint, such as a processor with thousands of pads. */
    private val partIndex: BoxIndex? by lazy { if (parts.size > FEW_PARTS) BoxIndex.of(parts.map { it.box }) else null }

    /** The part [key] names, if there is one. */
    fun part(key: ItemKey): PlacedItem? =
        if (key.part == ItemKey.Part.PAD) parts.getOrNull(key.index)?.takeIf { it.key == key } else parts.find { it.key == key }

    /** Calls [action] with each part whose box touches [area]. */
    fun forEachPart(area: Box, action: (PlacedItem) -> Unit) {
        fun offer(part: PlacedItem) {
            if (part.box.intersects(area)) action(part)
        }
        val index = partIndex
        if (index == null) parts.forEach(::offer) else index.forEach(area) { offer(parts[it]) }
    }

    override val layers: LayerSet = item.layers
    override val box: Box get() = form.box

    /** Everything in the footprint but texts, which is what it is picked by. */
    private val body = parts.filter { it.key.part != ItemKey.Part.FIELD && it.item !is BoardText }

    /** The hull of all that is on [layer]. */
    override fun shape(layer: Layer): Shape? = form.hull(layer).takeIf { it.size > 0 }

    override fun addTo(target: PolygonSet, layer: Layer, clearance: Int, error: Int, side: ErrorSide) {
        for (part in parts) {
            if (layer in part.layers &&
                (part as? DrawnItem)?.isVisible != false
            ) {
                part.addTo(target, layer, clearance, error, side)
            }
        }
    }

    override fun covers(p: Point, accuracy: Int): Boolean = p in form.boxWithoutTexts.inflated(accuracy)

    override fun isIn(area: Box, whole: Boolean, accuracy: Int): Boolean {
        val reach = area.inflated(accuracy)
        return when {
            whole -> form.boxWithoutTexts in reach
            !form.boxWithoutTexts.intersects(reach) -> false
            isBare -> true
            else -> body.any { it.isIn(reach, whole = false) }
        }
    }

    override fun isPickedBy(line: Polyline, whole: Boolean): Boolean = when {
        isBare -> line.picks(Rectangle(box.origin, Point(box.width.toInt(), box.height.toInt())), whole)
        whole -> body.all { it.isPickedBy(line, whole = true) }
        else -> body.any { it.isPickedBy(line, whole = false) }
    }

    private fun part(part: ItemKey.Part, index: Int) = ItemKey(key.handle, part, index)

    private val isBare: Boolean get() = item.pads.isEmpty() && item.zones.isEmpty() && item.drawings.isEmpty()

    private companion object {
        /** So many parts are looked through one by one. */
        const val FEW_PARTS = 24
    }
}

internal fun PolygonSet.grown(clearance: Int, error: Int, side: ErrorSide): PolygonSet {
    val growth = if (side == ErrorSide.OUTSIDE) clearance + error else clearance
    return copy().also { it.inflate(growth, CornerStyle.ROUNDED, error) }
}

private fun Box.meets(segment: Segment): Boolean =
    segment.a in this || Rectangle(origin, Point(width.toInt(), height.toInt())).collides(segment)

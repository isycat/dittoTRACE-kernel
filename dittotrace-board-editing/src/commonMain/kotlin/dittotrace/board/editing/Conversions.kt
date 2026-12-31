package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.ItemKey
import dittotrace.board.NetItem
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.view.BarcodeForm
import dittotrace.board.view.BoardView
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.GraphicForm
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TextForm
import dittotrace.board.view.closedLines
import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.drawing.addTo
import dittotrace.drawing.toPolyline
import dittotrace.geometry.Arc
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.forgetArcs
import dittotrace.geometry.fracture
import dittotrace.geometry.inflate
import dittotrace.geometry.isArcSegment
import dittotrace.geometry.resized
import dittotrace.geometry.simplify
import dittotrace.geometry.unite
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.model.Uuid
import kotlin.random.Random

/** Lines are taken to go on from each other where their ends are nearer than this. */
private const val REACH = 101

/** How far off the straight lines are that take the place of a curve. */
private const val CURVE_ERROR = 5000

/** How an area is made from items. */
sealed interface AreaKind {
    /** The areas that lines go about, and those of closed items. The width of the lines does not count. */
    data object Within : AreaKind

    /** All that the items cover, and [gap] around it. */
    data class Covered(val gap: Int = 0) : AreaKind
}

/** The [areas] that are made from items, and the handles of the items that are in them. */
class ItemAreas(val areas: List<Polygon>, val used: Set<Int>)

/** The areas that the items [handles] make. Open lines that do not close with others make none. */
fun BoardView.areasOf(handles: List<Int>, kind: AreaKind): ItemAreas {
    val placed = handles.mapNotNull { handle -> this[ItemKey(handle)]?.let { handle to it } }
    val isCovered = kind is AreaKind.Covered
    val areas = PolygonSet()
    val used = LinkedHashSet<Int>()
    for ((handle, item) in placed) {
        val area = if (isCovered) coveredBy(item) else areaOf(item)
        if (area == null || area.isEmpty()) continue
        areas.add(area)
        used += handle
    }
    if (kind is AreaKind.Covered) {
        areas.forgetArcs()
        areas.simplify()
        if (kind.gap > 0) areas.inflate(kind.gap, CornerStyle.ROUNDED, CURVE_ERROR)
    } else {
        val lines = placed.mapNotNull { (handle, item) -> item.item.line()?.let { handle to it } }
        for (closed in closedLines(lines.map { Graphic(it.second) }, CURVE_ERROR, REACH)) {
            if (closed.line.size < 2) continue
            areas.add(PolygonSet(closed.line))
            closed.parts.mapTo(used) { lines[it].first }
        }
    }
    return ItemAreas(areas.polygons.toList(), used)
}

/** The figure of a shape or track that has no area by itself, or is one with an outline of its own. */
private fun BoardItem.line(): Figure? = when (this) {
    is BoardShape -> figure
    is TrackSegment -> Figure.Segment(start, end)
    is TrackArc -> Figure.Arc.through(start, mid, end)
    else -> null
}

/** What an item that is not a line has as its area. */
private fun areaOf(item: PlacedItem): PolygonSet? {
    val source = item.item
    val form = (item as? DrawnItem)?.form
    return when {
        source is Zone -> source.outline?.let { PolygonSet(mutableListOf(it.copy())) }
        item is PadItem -> item.copper()
        form is TextForm -> form.glyphArea(CURVE_ERROR, ErrorSide.INSIDE)
        form is BarcodeForm -> PolygonSet().also { form.addTo(it, 0, CURVE_ERROR, ErrorSide.INSIDE) }
        else -> null
    }
}

private fun coveredBy(item: PlacedItem): PolygonSet? {
    val form = (item as? DrawnItem)?.form
    return when {
        form is BarcodeForm -> form.hull(0)
        form is GraphicForm || item.item.line() != null || item.item is Via -> PolygonSet().also { target ->
            for (layer in item.shownLayers()) item.addTo(target, layer, 0, CURVE_ERROR, ErrorSide.INSIDE)
        }
        else -> areaOf(item)
    }
}

private fun PadItem.copper() = PolygonSet().also { target ->
    for (layer in shownLayers()) target.unite(PolygonSet().also { addTo(it, layer, 0, CURVE_ERROR, ErrorSide.INSIDE) })
}

/** The layers on which this item looks different. */
private fun PlacedItem.shownLayers(): List<Layer> = when (val item = item) {
    is Pad -> item.stack.shapes.keys.toList()
    is Via -> item.stack.shapes.keys.toList()
    else -> layers.take(1)
}

/** What is made from items. [keepsOriginals] says whether those stay. */
data class Conversion(val layer: Layer, val keepsOriginals: Boolean = false)

/**
 * The board of this view with polygons in place of the items [handles]. Their lines have a [width], or where that is null the one of
 * the shape or track most to the left. Null where the items make no area.
 */
fun BoardView.withPolygonsFrom(handles: List<Int>, kind: AreaKind, conversion: Conversion, random: Random, width: Int? = 0): Board? {
    val pen =
        width ?: handles.mapNotNull { board.items[it].linePlace() }.minWithOrNull(compareBy({ it.first.x }, { it.first.y }))?.second ?: 0
    // The gap is between the items and the edge of the line around them.
    val wanted = if (kind is AreaKind.Covered && kind.gap > 0) AreaKind.Covered(kind.gap + (pen + 1) / 2) else kind
    val fill = if (width == 0 && kind == AreaKind.Within) Fill(Fill.Kind.OUTLINE) else Fill()
    return converted(areasOf(handles, wanted), conversion) { area ->
        val single = PolygonSet(mutableListOf(area)).also { if (area.holes.isNotEmpty()) it.fracture() }
        single.polygons.map { polygon ->
            BoardShape(Uuid.random(random), Graphic(Figure.Polygon(polygon.outline), Stroke(pen), fill), conversion.layer)
        }
    }
}

/** The board of this view with zones like [model] in place of the items [handles]. Null where those make no area. */
fun BoardView.withZonesFrom(handles: List<Int>, kind: AreaKind, conversion: Conversion, model: Zone, random: Random): Board? =
    converted(areasOf(handles, kind), conversion) { area -> listOf(model.copy(id = Uuid.random(random), outline = area)) }

private fun BoardView.converted(made: ItemAreas, conversion: Conversion, items: (Polygon) -> List<BoardItem>): Board? {
    if (made.areas.isEmpty()) return null
    return board.edited {
        if (!conversion.keepsOriginals) made.used.forEach(::remove)
        made.areas.flatMap(items).forEach(::add)
    }
}

private fun BoardItem.linePlace(): Pair<Point, Int>? = when (this) {
    is BoardShape -> graphic.stroke.width
    is TrackSegment -> width
    is TrackArc -> width
    else -> null
}?.let { width -> ownPlace()?.let { it to width } }

/** What lines are made as. */
enum class LineKind { SHAPES, TRACKS }

/**
 * This board with lines of [kind] in place of the outlines of the shapes and zones [handles]. They are as wide as the lines of the
 * original, or [width] where that has none, and tracks are on its net. Items that have no outline stay.
 */
fun Board.withLinesFrom(handles: List<Int>, kind: LineKind, conversion: Conversion, random: Random, width: Int): Board = edited {
    for (handle in handles) {
        val item = items[handle]
        val lines = item.outlines().flatMap { it.lines() }.ifEmpty { continue }
        val ownWidth = when (item) {
            is BoardShape -> item.graphic.stroke.width
            is Zone -> item.style.minWidth
            else -> 0
        }
        val pen = if (ownWidth > 0) ownWidth else width
        val net = (item as? NetItem)?.net ?: Nets.NONE
        for (line in lines) {
            when (kind) {
                LineKind.SHAPES -> add(BoardShape(Uuid.random(random), Graphic(line, Stroke(pen)), conversion.layer))
                LineKind.TRACKS -> add(trackOf(line, pen, conversion.layer, net, Uuid.random(random)))
            }
        }
        if (!conversion.keepsOriginals) remove(handle)
    }
}

private fun BoardItem.outlines(): List<Polyline> = when (this) {
    is Zone -> outline?.let { listOf(it.outline) + it.holes }.orEmpty()
    is BoardShape -> when (figure) {
        is Figure.Segment, is Figure.Arc, is Figure.Bezier -> listOf(figure.toPolyline(CURVE_ERROR))
        else -> closedLines(listOf(graphic), CURVE_ERROR, REACH).map { it.line }.ifEmpty { listOf(figure.toPolyline(CURVE_ERROR)) }
    }
    else -> emptyList()
}

/** The straight parts and arcs that this line is made of. */
private fun Polyline.lines(): List<Figure> = buildList {
    for (i in 0 until segmentCount) {
        val segment = segment(i)
        if (!segment.isPoint && !isArcSegment(i)) add(Figure.Segment(segment.a, segment.b))
    }
    arcs.filter { it.start != it.end }.mapTo(this) { it.figure() }
}

private fun trackOf(line: Figure, width: Int, layer: Layer, net: Int, id: Uuid): BoardItem = when (line) {
    is Figure.Arc -> TrackArc(id, line.start, line.mid, line.end, width, layer, net)
    is Figure.Segment -> TrackSegment(id, line.start, line.end, width, layer, net)
    else -> error("Tracks are straight or arcs")
}

/**
 * This board with an arc beside the item [handle]: a slight one of the same kind for a line, and for an arc that is a shape a track,
 * and the other way round. Null for other items.
 */
fun Board.withArcFrom(handle: Int, random: Random): Board? {
    val id = Uuid.random(random)
    val arc = when (val item = items[handle]) {
        is TrackSegment -> TrackArc(id, item.start, bulge(item.start, item.end), item.end, item.width, item.layer, item.net)
        is TrackArc -> BoardShape(id, Graphic(Figure.Arc.through(item.start, item.mid, item.end), Stroke(item.width)), item.layer)
        is BoardShape -> when (val figure = item.figure) {
            is Figure.Segment -> {
                val curve = Figure.Arc.through(figure.start, bulge(figure.start, figure.end), figure.end)
                BoardShape(id, Graphic(curve, item.graphic.stroke), item.layer)
            }
            is Figure.Arc -> TrackArc(id, figure.start, figure.mid, figure.end, item.graphic.stroke.width, item.layer, item.net)
            else -> return null
        }
        else -> return null
    }
    return edited { add(arc) }
}

/** A place beside the middle of a line, a tenth of its length away. */
private fun bulge(start: Point, end: Point): Point {
    val way = end - start
    return start + way / 2 + way.perpendicular.resized((way.length * BULGE).rounded())
}

private const val BULGE = 0.1

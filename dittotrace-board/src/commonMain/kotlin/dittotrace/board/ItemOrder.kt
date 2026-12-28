package dittotrace.board

import dittotrace.drawing.Figure
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Transform
import dittotrace.geometry.normalized
import dittotrace.geometry.toList
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import dittotrace.model.compareNatural
import dittotrace.model.copperStack

/**
 * The order in which files hold items, which follows what the items are and not when they were made. Where that is not enough, their ids
 * decide, or whatever is given as `last`.
 */
object ItemOrder {
    private val byId = compareBy<BoardItem> { it.id }

    private val layerSets = Comparator<LayerSet> { a, b ->
        val first = a.iterator()
        val second = b.iterator()
        while (first.hasNext() && second.hasNext()) {
            val order = first.next().compareTo(second.next())
            if (order != 0) return@Comparator order
        }
        first.hasNext().compareTo(second.hasNext())
    }

    private val natural = Comparator<String> { a, b -> compareNatural(a, b).let { if (it != 0) it else a.compareTo(b) } }

    /** Footprints and constraints, where all are of one kind. */
    val byLayers: Comparator<BoardItem> = compareBy<BoardItem, LayerSet>(layerSets) { it.layers }.thenBy { it.id }

    /** Groups and generators by the layers that their members, which [find] knows, are on. */
    fun byMemberLayers(find: (Uuid) -> BoardItem?): Comparator<BoardItem> {
        val known = HashMap<Uuid, LayerSet>()

        fun layers(item: BoardItem): LayerSet {
            known[item.id]?.let { return it }
            known[item.id] = item.layers
            val members = when (item) {
                is Group -> item.members
                is Generator -> item.members
                else -> emptyList()
            }
            val layers = members.fold(item.layers) { all, member -> find(member)?.let { all or layers(it) } ?: all }
            return layers.also { known[item.id] = it }
        }
        return compareBy<BoardItem, LayerSet>(layerSets) { layers(it) }.thenBy { it.id }
    }

    fun conductors(nets: Nets): Comparator<Conductor> = compareBy<Conductor> { nets.name(it.net) }
        .thenBy { if (it is Track) it.layer else (it as Via).first }
        .thenBy {
            when (it) {
                is TrackSegment -> 0
                is Via -> 1
                is TrackArc -> 2
            }
        }
        .thenBy { it.id }

    /** Points where they are on the board, for those of the footprint that [transform] puts there. */
    fun points(transform: Transform = Transform(), last: Comparator<in ReferencePoint> = byId): Comparator<ReferencePoint> =
        compareBy<ReferencePoint> { it.layer }.thenBy { transform.apply(it.at) }.thenBy { it.size }.then(last)

    private fun kindOf(item: BoardDrawing): DrawingKind = when (item) {
        is BoardShape -> DrawingKind.SHAPE
        is BoardPicture -> DrawingKind.PICTURE
        is BoardText -> DrawingKind.TEXT
        is BoardTextBox -> DrawingKind.TEXT_BOX
        is BoardTable -> DrawingKind.TABLE
        is Barcode -> DrawingKind.BARCODE
        is Dimension -> when (item.kind) {
            is Dimension.Aligned -> DrawingKind.ALIGNED_DIMENSION
            is Dimension.Leader -> DrawingKind.LEADER
            is Dimension.Center -> DrawingKind.CENTER_MARK
            is Dimension.Radial -> DrawingKind.RADIAL_DIMENSION
            is Dimension.Orthogonal -> DrawingKind.ORTHOGONAL_DIMENSION
        }
        is AlignmentTarget -> DrawingKind.TARGET
        is LocalGrid -> DrawingKind.GRID
        is GeneratedTable -> if (item.source is GeneratedTable.Holes) DrawingKind.HOLE_TABLE else DrawingKind.LAYER_TABLE
        is DrillMap -> DrawingKind.DRILL_MAP
    }

    private enum class DrawingKind {
        SHAPE,
        PICTURE,
        TEXT,
        TEXT_BOX,
        TABLE,
        BARCODE,
        ALIGNED_DIMENSION,
        LEADER,
        CENTER_MARK,
        RADIAL_DIMENSION,
        ORTHOGONAL_DIMENSION,
        TARGET,
        GRID,
        HOLE_TABLE,
        DRILL_MAP,
        LAYER_TABLE,
    }

    private fun layerOf(item: BoardDrawing): Layer = if (item is LayerItem) item.layer else Layer.UNDEFINED

    /** What is drawn on a board. */
    val drawings: Comparator<BoardDrawing> = drawings(byId)

    fun drawings(last: Comparator<in BoardDrawing>): Comparator<BoardDrawing> = compareBy(::kindOf).thenBy(::layerOf).then { a, b ->
        when (a) {
            is BoardShape -> boardShapes.compare(a, b as BoardShape)
            is BoardText -> boardTexts.compare(a, b as BoardText)
            is BoardTextBox -> boxes.compare(a, b as BoardTextBox)
            is BoardTable -> tables.compare(a.body, (b as BoardTable).body)
            is GeneratedTable -> tables.compare(a.body, (b as GeneratedTable).body)
            is Barcode -> barcodes.compare(a, b as Barcode)
            else -> 0
        }
    }.then(last)

    /** What is drawn on a footprint that is turned by [rotation]. */
    fun footprintDrawings(rotation: Angle = Angle.ZERO, last: Comparator<in BoardDrawing> = byId): Comparator<BoardDrawing> {
        val texts = footprintTexts(rotation)
        return compareBy(::kindOf).thenBy(::layerOf).then { a, b ->
            when (a) {
                is BoardShape -> footprintShapes.compare(a, b as BoardShape)
                is BoardText -> texts.compare(a, b as BoardText)
                else -> 0
            }
        }.then(last)
    }

    private fun shapeKind(figure: Figure): FigureKind = when (figure) {
        is Figure.Segment -> FigureKind.SEGMENT
        is Figure.Rectangle -> FigureKind.RECTANGLE
        is Figure.Arc -> FigureKind.ARC
        is Figure.Circle -> FigureKind.CIRCLE
        is Figure.Polygon -> FigureKind.POLYGON
        is Figure.Bezier -> FigureKind.BEZIER
        is Figure.Ellipse -> if (figure.isArc) FigureKind.ELLIPSE_ARC else FigureKind.ELLIPSE
    }

    private enum class FigureKind { SEGMENT, RECTANGLE, ARC, CIRCLE, POLYGON, BEZIER, ELLIPSE, ELLIPSE_ARC }

    /** The first and the last point that a figure is given by. */
    private fun firstPoint(figure: Figure): Point = when (figure) {
        is Figure.Segment -> figure.start
        is Figure.Rectangle -> figure.start
        is Figure.Arc -> figure.start
        is Figure.Circle -> figure.center
        is Figure.Bezier -> figure.start
        else -> Point.ZERO
    }

    private fun lastPoint(figure: Figure): Point = when (figure) {
        is Figure.Segment -> figure.end
        is Figure.Rectangle -> figure.end
        is Figure.Arc -> figure.end
        is Figure.Circle -> figure.edge
        is Figure.Bezier -> figure.end
        else -> Point.ZERO
    }

    private val corners = Comparator<Polyline> { a, b ->
        if (a.size != b.size) return@Comparator a.size.compareTo(b.size)
        a.indices.firstNotNullOfOrNull { i -> a[i].compareTo(b[i]).takeIf { it != 0 } } ?: 0
    }

    /** Orders what two figures of one kind have beside their first and last points. */
    private val details = Comparator<Figure> { a, b ->
        when (a) {
            is Figure.Arc -> a.mid.compareTo((b as Figure.Arc).mid)
            is Figure.Bezier -> compareValuesBy(a, b as Figure.Bezier, { it.startControl }, { it.endControl })
            is Figure.Polygon -> corners.compare(a.line, (b as Figure.Polygon).line)
            is Figure.Ellipse -> compareValuesBy(
                a,
                b as Figure.Ellipse,
                { it.center },
                { it.majorRadius },
                { it.minorRadius },
                { it.rotation },
                { it.startAngle },
                { it.endAngle },
            )
            else -> 0
        }
    }

    private val footprintShapes = compareBy<BoardShape> { shapeKind(it.figure) }
        .thenBy { firstPoint(it.figure) }
        .thenBy { lastPoint(it.figure) }
        .thenBy(details) { it.figure }
        .thenBy { it.graphic.stroke.width }

    private val figures = compareBy(::firstPoint).thenBy(::lastPoint).thenBy(::shapeKind)
        .thenBy { if (it is Figure.Rectangle) it.cornerRadius else 0 }
        .then(details)

    private val boardShapes = compareBy<BoardShape, Figure>(figures) { it.figure }
        .thenBy { it.graphic.stroke.width }
        .thenBy { it.graphic.stroke.style }
        .thenBy { it.graphic.fill.kind }

    private val boardTexts = compareBy<BoardText> { it.content.format }.thenBy { it.at }.thenBy { it.content.text }

    private val boxes = compareBy<BoardTextBox, Figure>(figures) { it.outline }
        .thenBy { it.border.width }
        .thenBy { it.border.style }
        .thenBy { it.content.format }
        .thenBy { it.content.link }
        .thenBy { it.content.text }

    private val sizes = Comparator<List<Int>> { a, b ->
        if (a.size != b.size) return@Comparator a.size.compareTo(b.size)
        a.indices.firstNotNullOfOrNull { i -> a[i].compareTo(b[i]).takeIf { it != 0 } } ?: 0
    }

    private val tables = compareBy<TableBody> { it.cells.size }
        .thenBy(sizes) { it.columnWidths }
        .thenBy(sizes) { it.rowHeights }
        .then { a, b ->
            a.cells.indices.firstNotNullOfOrNull { i -> boxes.compare(a.cells[i].box, b.cells[i].box).takeIf { it != 0 } } ?: 0
        }

    private val barcodes = compareBy<Barcode>(
        { it.at },
        { it.text },
        { it.size },
        { it.textHeight },
        { it.kind },
        { it.angle },
        { it.redundancy },
    )

    private fun footprintTexts(rotation: Angle) = compareBy<BoardText>(
        { it.at },
        { (it.content.format.angle + rotation).normalized() },
        { it.content.format.size },
        { it.content.format.thickness },
        { it.content.format.isBold },
        { it.content.format.isItalic },
        { it.content.format.isMirrored },
        { it.content.format.lineSpacing },
        { it.content.text },
    )

    private val padShapes = Comparator<Pad> { a, b ->
        if (a.stack === b.stack) return@Comparator 0
        // The lowest layer on which two pads differ decides.
        val layers = if (a.stack.mode == PadStack.Mode.SAME && b.stack.mode == PadStack.Mode.SAME) {
            listOf(Layer.FRONT_COPPER)
        } else {
            LayerSet.ALL_COPPER.copperStack().asReversed()
        }
        layers.firstNotNullOfOrNull { layer ->
            compareValuesBy(a.stack.shape(layer), b.stack.shape(layer), { it.size }, { it.kind }).takeIf { it != 0 }
        } ?: 0
    }

    val pads: Comparator<Pad> = pads(byId)

    fun pads(last: Comparator<in Pad>): Comparator<Pad> = compareBy<Pad, String>(natural) { it.number }
        .thenBy { it.at }
        .then(padShapes)
        .thenBy(layerSets) { it.layers }
        .then(last)

    fun zones(nets: Nets, last: Comparator<in Zone> = byId): Comparator<Zone> = compareBy<Zone, LayerSet>(layerSets) { it.layers }
        .thenBy { it.teardrop }
        .thenBy { it.priority }
        .thenBy { nets.name(it.net) }
        .thenBy(natural) { it.name }
        .thenBy { it.rule != null }
        .then { a, b ->
            val rule = a.rule
            val other = b.rule
            if (rule != null && other != null) rules.compare(rule, other) else styles.compare(a.style, b.style)
        }
        .thenBy { it.style.edge }
        .thenBy { it.style.hatch.gap }
        .then { a, b -> outlines(a, b) }
        .then(last)

    private val rules = compareBy<RuleArea> { it.placesFootprints }.then { a, b ->
        if (a.placesFootprints) {
            natural.compare(a.source.name, b.source.name)
        } else {
            compareValuesBy(
                a,
                b,
                { it.forbidsFills },
                { it.forbidsFootprints },
                { it.forbidsPads },
                { it.forbidsTracks },
                { it.forbidsVias },
            )
        }
    }

    private val styles = compareBy<ZoneStyle>(
        { it.padJoin }, { it.corners }, { it.cornerRadius }, { it.islands }, { it.minIslandArea }, { it.thermalGap },
        { it.spokeWidth }, { it.mode }, { it.clearance },
    )

    private fun outlines(a: Zone, b: Zone): Int {
        val first = a.outline?.contours.orEmpty()
        val second = b.outline?.contours.orEmpty()
        val count = first.sumOf { it.size }.compareTo(second.sumOf { it.size })
        if (count != 0) return count
        val points = first.asSequence().flatMap { it.points.toList() }.zip(second.asSequence().flatMap { it.points.toList() })
        return points.map { (p, q) -> p.compareTo(q) }.firstOrNull { it != 0 } ?: 0
    }
}

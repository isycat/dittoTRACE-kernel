package dittotrace.easyeda

import dittotrace.board.BoardDrawing
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.Vector
import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.Graphic
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.drawing.VerticalAlign
import dittotrace.drawing.box
import dittotrace.drawing.files.DrawingUse
import dittotrace.drawing.files.readSvgPath
import dittotrace.files.Json
import dittotrace.footprints.FootprintStyle
import dittotrace.footprints.withCourtyard
import dittotrace.footprints.withNames
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.RealPoint
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.syntax.SyntaxError
import kotlin.random.Random

/** Where the drawing of a footprint has its origin. */
internal class Frame(val origin: RealPoint) {
    /**
     * In nanometres. EasyEDA rounds what was drawn in millimetres to four places of its unit, which this makes good: 5.9055 is
     * 1.499997 mm and becomes 1.5 mm.
     */
    fun length(value: Double): Int = (value * UNIT * STEPS_PER_MM).rounded() * STEP

    fun place(point: RealPoint): Point = Point(length(point.x - origin.x), length(point.y - origin.y))

    private companion object {
        const val STEP = 100
        const val STEPS_PER_MM = 10_000
    }
}

/** Reads the drawing of a footprint of EasyEDA. */
internal class FootprintReader(private val drawing: Json.Object, private val unread: Unread, private val random: Random) {
    private val frame = Frame(RealPoint(drawing.amount("head.x"), drawing.amount("head.y")))
    private val pads = PadReader(frame, random)
    private val shapes = drawing.shapes()

    fun footprint(source: LibraryId, description: String): Footprint {
        val read = shapes.filter { it.kind in PADS }.mapNotNull { shape ->
            val pad = when (shape.kind) {
                "PAD" -> pads.pad(shape)
                "HOLE" -> pads.hole(shape)
                else -> pads.via(shape)
            }
            if (pad == null) unread += shape.kind
            pad
        }
        val drawings = shapes.filter { it.kind !in PADS }.flatMap(::drawings)
        val body = body(drawings)
        val isSurface = read.none { it.kind == Pad.Kind.PLATED_HOLE }
        val bare = Footprint(
            Uuid.random(random),
            source,
            Layer.FRONT_COPPER,
            pads = read,
            drawings = drawings,
            description = description,
            mounting = if (isSurface) Footprint.Mounting.SURFACE else Footprint.Mounting.THROUGH_HOLE,
        )
        return bare.withCourtyard(COURTYARD, body, FootprintStyle.USUAL, random).withNames(body, FootprintStyle.USUAL, random)
    }

    /** The box of the part: as it is drawn, or else as its 3D model is. */
    private fun body(drawings: List<BoardDrawing>): Box? {
        val drawn = drawings.filterIsInstance<BoardShape>().filter { it.layer == Layer.FRONT_FABRICATION }
            .fold(Box.EMPTY) { box, shape -> box.merged(shape.figure.box()) }
        val box = if (drawn.isEmpty) outline.map(frame::place).fold(Box.EMPTY) { box, point -> box.merged(point) } else drawn
        return box.takeIf { !it.isEmpty && it.width > 0 && it.height > 0 }
    }

    private fun drawings(shape: Shape): List<BoardDrawing> = when (shape.kind) {
        "TRACK" -> on(shape, 2) {
            val points = shape.points(LINE).map(frame::place)
            lines(points.zipWithNext { a, b -> Figure.Segment(a, b) }.filter { it.start != it.end }, shape.number(1), it)
        }
        "CIRCLE" -> on(shape, ROUND_LAYER) {
            lines(listOf(Figure.Circle(frame.place(shape.point(1)), frame.length(shape.number(ROUND)))), shape.number(ROUND_WIDTH), it)
        }
        "ARC" -> on(shape, 2) { layer -> lines(readSvgPath(shape.text(LINE), USE, frame.origin).map { it.figure }, shape.number(1), layer) }
        "RECT" -> on(shape, ROUND_LAYER) {
            val start = shape.point(1)
            val isFilled = shape.text(RECT_FILL).let { fill -> fill.isNotEmpty() && fill != "none" }
            val figure = Figure.Rectangle(frame.place(start), frame.place(start + shape.point(ROUND)))
            lines(listOf(figure), shape.number(RECT_WIDTH), it, isFilled)
        }
        "SOLIDREGION" -> on(shape, 1) { region(shape, it) }
        "TEXT" -> text(shape)
        "SVGNODE" -> emptyList()
        else -> {
            unread += shape.kind
            emptyList()
        }
    }

    private fun on(shape: Shape, i: Int, read: (Layer) -> List<BoardDrawing>): List<BoardDrawing> {
        val layer = LAYERS[shape.text(i)]
        if (layer == null) unread += shape.kind
        return layer?.let(read).orEmpty()
    }

    private fun lines(figures: List<Figure>, width: Double, layer: Layer, isFilled: Boolean = false): List<BoardDrawing> {
        val fill = if (isFilled) Fill(Fill.Kind.OUTLINE) else Fill.NONE
        return figures.map { BoardShape(Uuid.random(random), Graphic(it, Stroke(frame.length(width)), fill), layer) }
    }

    /** An area, or the line around it where that says more: on layers that show the part, and for an opening in the board. */
    private fun region(shape: Shape, layer: Layer): List<BoardDrawing> {
        val isOpening = shape.text(REGION_KIND) == "npth"
        if (shape.text(REGION_KIND) == "cutout") {
            if (layer !in OUTLINED) unread += shape.kind
            return emptyList()
        }
        val isOutline = isOpening || layer in OUTLINED
        val use = if (isOutline) USE.copy(lineWidth = FootprintStyle.USUAL.fabricationWidth) else USE.copy(isOutline = false)
        return readSvgPath(shape.text(REGION), use, frame.origin)
            .map { BoardShape(Uuid.random(random), it, if (isOpening) Layer.EDGE_CUTS else layer) }
    }

    /** The reference and the name are fields, and no texts. */
    private fun text(shape: Shape): List<BoardDrawing> {
        val text = shape.text(TEXT)
        if (shape.text(1) != "L" || text.isEmpty() || shape.text(TEXT + 2) == "none") return emptyList()
        return on(shape, TEXT_LAYER) { layer ->
            val size = frame.length(shape.number(TEXT_SIZE))
            val format = TextFormat(
                Point(size, size),
                thickness = frame.length(shape.number(TEXT_WIDTH)),
                angle = Angle(shape.number(TEXT_TURN)),
                horizontal = HorizontalAlign.LEFT,
                vertical = VerticalAlign.BOTTOM,
                isMirrored = layer.isBack,
            )
            listOf(BoardText(Uuid.random(random), StyledText(text, format), frame.place(shape.point(2)), layer))
        }
    }

    private val modelNode = shapes.firstOrNull { it.kind == "SVGNODE" }?.let {
        try {
            it.json() as? Json.Object
        } catch (_: SyntaxError) {
            null
        }
    }

    /** The points of the outline of the model as it is seen from above. */
    private val outline = modelNode?.list("childNodes").orEmpty().filterIsInstance<Json.Object>().flatMap {
        pointsIn(it.said("attrs.points"))
    }

    fun model(): EasyEdaModel? {
        val node = modelNode?.get("attrs") as? Json.Object ?: return null
        val id = node.said("uuid").ifEmpty { return null }
        val middle = if (outline.isEmpty()) {
            pointsIn(node.said("c_origin")).firstOrNull() ?: frame.origin
        } else {
            RealPoint((outline.minOf { it.x } + outline.maxOf { it.x }) / 2, (outline.minOf { it.y } + outline.maxOf { it.y }) / 2)
        }
        val at = (middle - frame.origin) * UNIT
        val turns = node.said("c_rotation").split(',').map { it.trim().toDoubleOrNull() ?: 0.0 }
        fun turn(i: Int) = (FULL_TURN - turns.getOrElse(i) { 0.0 }).mod(FULL_TURN)
        return EasyEdaModel(id, node.said("title"), Vector(at.x, -at.y, node.amount("z") * UNIT), Vector(turn(0), turn(1), turn(2)))
    }

    private companion object {
        val PADS = setOf("PAD", "HOLE", "VIA")
        val USE = DrawingUse(scale = UNIT)

        /** How far the courtyard is from the part, as in KiCad's own libraries. */
        const val COURTYARD = 250_000
        const val FULL_TURN = 360.0
        const val LINE = 4
        const val ROUND = 3
        const val ROUND_WIDTH = 4
        const val ROUND_LAYER = 5
        const val RECT_WIDTH = 8
        const val RECT_FILL = 9
        const val REGION = 3
        const val REGION_KIND = 4
        const val TEXT_WIDTH = 4
        const val TEXT_TURN = 5
        const val TEXT_LAYER = 7
        const val TEXT_SIZE = 9
        const val TEXT = 10

        val LAYERS = mapOf(
            "1" to Layer.FRONT_COPPER,
            "2" to Layer.BACK_COPPER,
            "3" to Layer.FRONT_SILK,
            "4" to Layer.BACK_SILK,
            "5" to Layer.FRONT_PASTE,
            "6" to Layer.BACK_PASTE,
            "7" to Layer.FRONT_MASK,
            "8" to Layer.BACK_MASK,
            "10" to Layer.EDGE_CUTS,
            "12" to Layer.COMMENTS,
            "13" to Layer.FRONT_FABRICATION,
            "14" to Layer.BACK_FABRICATION,
            "15" to Layer.DRAWINGS,
            // The body of the part, its leads, and the mark of its first pin.
            "99" to Layer.FRONT_FABRICATION,
            "100" to Layer.COMMENTS,
            "101" to Layer.COMMENTS,
        )

        /** Layers on which areas are drawn as the line around them. */
        val OUTLINED = setOf(Layer.FRONT_FABRICATION, Layer.BACK_FABRICATION, Layer.COMMENTS, Layer.DRAWINGS, Layer.EDGE_CUTS)
    }
}

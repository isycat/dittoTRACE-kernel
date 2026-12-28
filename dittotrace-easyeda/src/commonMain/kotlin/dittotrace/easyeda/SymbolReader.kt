package dittotrace.easyeda

import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.Graphic
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.LineStyle
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.drawing.VerticalAlign
import dittotrace.drawing.box
import dittotrace.drawing.files.DrawingUse
import dittotrace.drawing.files.readSvgPath
import dittotrace.files.Json
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.RealPoint
import dittotrace.geometry.normalized
import dittotrace.maths.rounded
import dittotrace.model.LibraryId
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.LibraryGraphic
import dittotrace.schematic.LibraryItem
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.LibraryText
import dittotrace.schematic.PinDirection
import dittotrace.schematic.PinShape
import dittotrace.schematic.PinType
import kotlin.math.abs

/** What the fields of a symbol say. */
internal data class PartFacts(
    val id: LibraryId,
    val prefix: String,
    val value: String,
    val footprint: LibraryId,
    val description: String,
    val dataSheet: String,
    val others: Map<String, String>,
)

/** Reads a symbol of EasyEDA, each unit of which is a drawing of its own. */
internal class SymbolReader(private val facts: PartFacts, private val unread: Unread) {
    /** Null where nothing is drawn. */
    fun symbol(units: List<Json.Object>): LibrarySymbol? {
        val drawn = units.map { it.shapes() }
        val items = drawn.flatMapIndexed { i, shapes -> UnitReader(shapes, i + 1, unread).items() }
        if (items.isEmpty()) return null
        val pins = drawn.flatten().filter { it.kind == "P" }.map(::PinShapes)
        return LibrarySymbol(
            facts.id,
            fields(items),
            items,
            unitCount = units.size,
            showsPinNames = pins.any { it.isNameShown },
            showsPinNumbers = pins.any { it.isNumberShown },
        )
    }

    /** The reference stands over the symbol and the value under it. */
    private fun fields(items: List<LibraryItem>): List<Field> {
        val box = items.fold(Box.EMPTY) { box, item ->
            when (item) {
                is LibraryPin -> box.merged(item.at).merged(item.root)
                is LibraryGraphic -> box.merged(item.graphic.figure.box())
                else -> box
            }
        }
        val usual = TextFormat(Point(LibraryPin.DEFAULT_TEXT_SIZE, LibraryPin.DEFAULT_TEXT_SIZE))
        fun field(kind: FieldKind, text: String, y: Int = 0, name: String = kind.fixedName.orEmpty(), isVisible: Boolean = false) =
            Field(kind, name, StyledText(text, usual), Point(0, y), isVisible = isVisible)
        return listOf(
            field(FieldKind.REFERENCE, facts.prefix, box.top - GRID, isVisible = true),
            field(FieldKind.VALUE, facts.value, box.bottom + GRID, isVisible = true),
            field(FieldKind.FOOTPRINT, "${facts.footprint}"),
            field(FieldKind.DATASHEET, facts.dataSheet),
            field(FieldKind.DESCRIPTION, facts.description),
        ) + facts.others.filterValues { it.isNotEmpty() }.map { (name, text) -> field(FieldKind.USER, text, name = name) }
    }

    private companion object {
        /** A tenth of an inch, on which pins stand. */
        const val GRID = 25_400
    }
}

/** The parts of a pin, with `^^` between them: the pin, its dot, its line, its name, its number, and the marks of inverted and clock pins. */
private class PinShapes(shape: Shape) {
    private val parts = shape.whole.split("^^").map(::Shape)

    private fun part(i: Int) = parts.getOrNull(i) ?: Shape("")

    val main: Shape = part(0)
    val line: String get() = part(LINE).kind
    val name: String get() = part(NAME).text(TEXT)
    val isNameShown: Boolean get() = part(NAME).kind == SHOWN && name.isNotEmpty()
    val number: String get() = part(NUMBER).text(TEXT)
    val isNumberShown: Boolean get() = part(NUMBER).kind == SHOWN
    val shape: PinShape
        get() {
            val isInverted = part(INVERTED).kind == SHOWN
            val isClock = part(CLOCK).kind == SHOWN
            return when {
                isInverted -> if (isClock) PinShape.INVERTED_CLOCK else PinShape.INVERTED
                isClock -> PinShape.CLOCK
                else -> PinShape.LINE
            }
        }

    private companion object {
        const val SHOWN = "1"
        const val LINE = 2
        const val NAME = 3
        const val NUMBER = 4
        const val INVERTED = 5
        const val CLOCK = 6
        const val TEXT = 4
    }
}

private class UnitReader(private val shapes: List<Shape>, private val unit: Int, private val unread: Unread) {
    private val pins = shapes.filter { it.kind == "P" }.map(::PinShapes)
    private val origin = origin()

    /** The rectangle that is the body, and so is filled as bodies are. */
    private val body = shapes.filter { it.kind == "R" }.maxByOrNull { it.number(WIDTH) * it.number(WIDTH + 1) }

    /** The middle of the pins, as far as it lets the first of them stand on the grid of a tenth of an inch. */
    private fun origin(): RealPoint {
        val ends = pins.map { it.main.point(PIN_AT) }
        if (ends.isEmpty()) return shapes.firstOrNull()?.point(1) ?: RealPoint.ZERO
        fun middle(values: List<Double>) = values[0] + ((values.min() + values.max()) / 2 - values[0]).let { (it / GRID).rounded() * GRID }
        return RealPoint(middle(ends.map { it.x }), middle(ends.map { it.y }))
    }

    private fun length(value: Double) = (value * UNIT * PER_MM).rounded()

    private fun place(point: RealPoint) = Point(length(point.x - origin.x), length(point.y - origin.y))

    fun items(): List<LibraryItem> = pins.map(::pin) + shapes.filter { it.kind != "P" }.flatMap(::item)

    private fun pin(pin: PinShapes): LibraryPin {
        val at = place(pin.main.point(PIN_AT))
        val ends = readSvgPath(pin.line, USE, origin).mapNotNull { it.figure as? Figure.Segment }.flatMap { listOf(it.start, it.end) }
        val way = ends.maxByOrNull { (it - at).length }?.let { it - at } ?: Point.ZERO
        val direction = when {
            abs(way.x) >= abs(way.y) && way != Point.ZERO -> if (way.x > 0) PinDirection.RIGHT else PinDirection.LEFT
            way != Point.ZERO -> if (way.y > 0) PinDirection.DOWN else PinDirection.UP
            else -> TURNS[(pin.main.number(PIN_TURN) / QUARTER).rounded().mod(TURNS.size)]
        }
        return LibraryPin(
            pin.number,
            pin.name,
            // Next to all pins of EasyEDA say nothing of their kind. A passive one can be joined with any other.
            TYPES[pin.main.number(PIN_TYPE).rounded()] ?: PinType.PASSIVE,
            pin.shape,
            at,
            direction,
            way.length,
            isVisible = pin.main.text(1) != "none",
            unit = unit,
            bodyStyle = 1,
        )
    }

    private fun item(shape: Shape): List<LibraryItem> = when (shape.kind) {
        "R" -> {
            val start = shape.point(1)
            val end = start + shape.point(WIDTH)
            val style = Style(shape, WIDTH + 2)
            val fill = if (shape === body && !style.isFilled) Fill(Fill.Kind.BACKGROUND) else style.fill
            graphics(listOf(Figure.Rectangle(place(start), place(end), length(shape.number(ROUND)))), style.stroke, fill)
        }
        "C" -> styled(shape, ROUND + 1, Figure.Circle(place(shape.point(1)), length(shape.number(ROUND))))
        "E" -> styled(shape, ROUND + 2, oval(shape))
        "PL" -> styled(shape, 2, Figure.Polygon(line(shape, isClosed = false)))
        "PG" -> styled(shape, 2, Figure.Polygon(line(shape, isClosed = true)))
        "PT" -> path(shape, Style(shape, 2))
        "A" -> path(shape, Style(shape, ROUND))
        "T" -> listOfNotNull(text(shape))
        else -> {
            unread += shape.kind
            emptyList()
        }
    }

    private fun line(shape: Shape, isClosed: Boolean) = Polyline(shape.points(1).map(::place), isClosed)

    private fun oval(shape: Shape): Figure {
        val (x, y) = shape.point(ROUND)
        val center = place(shape.point(1))
        return when {
            x == y -> Figure.Circle(center, length(x))
            x > y -> Figure.Ellipse(center, length(x), length(y))
            else -> Figure.Ellipse(center, length(y), length(x), Angle.QUARTER)
        }
    }

    private fun path(shape: Shape, style: Style): List<LibraryItem> {
        val areas = if (style.isFilled) readSvgPath(shape.text(1), USE.copy(isOutline = false), origin) else emptyList()
        return graphics(areas.map { it.figure }, Stroke(0), style.fill) +
            graphics(readSvgPath(shape.text(1), USE, origin).map { it.figure }, style.stroke)
    }

    /** What stands from value [i] on: the colour of the line, its width and its kind, and the colour of the inside. */
    private inner class Style(shape: Shape, i: Int) {
        val stroke = Stroke(length(shape.number(i + 1)), LINES[shape.text(i + 2)] ?: LineStyle.DEFAULT)
        val isFilled = shape.text(i + FILL).let { it.isNotEmpty() && it != "none" }
        val fill = if (isFilled) Fill(Fill.Kind.OUTLINE) else Fill.NONE
    }

    private fun styled(shape: Shape, i: Int, figure: Figure): List<LibraryItem> =
        Style(shape, i).let { graphics(listOf(figure), it.stroke, it.fill) }

    private fun graphics(figures: List<Figure>, stroke: Stroke, fill: Fill = Fill.NONE) =
        figures.map { LibraryGraphic(Graphic(it, stroke, fill), unit, bodyStyle = 1) }

    /** The name and the prefix of the part are fields, and no texts. */
    private fun text(shape: Shape): LibraryItem? {
        val text = shape.text(TEXT)
        if (shape.text(1) != "L" || text.isEmpty() || shape.text(TEXT + 1) == "0") return null
        val points = shape.text(TEXT_SIZE).removeSuffix("pt").toDoubleOrNull() ?: USUAL_POINTS
        val size = (points / USUAL_POINTS * LibraryPin.DEFAULT_TEXT_SIZE).rounded()
        val format = TextFormat(
            Point(size, size),
            angle = Angle(-shape.number(TEXT_TURN)).normalized(),
            horizontal = ALIGNS[shape.text(TEXT + 2)] ?: HorizontalAlign.LEFT,
            vertical = VerticalAlign.BOTTOM,
        )
        return LibraryText(StyledText(text, format), place(shape.point(2)), unit, bodyStyle = 1)
    }

    private companion object {
        const val PER_MM = 10_000
        val USE = DrawingUse(PER_MM, scale = UNIT)

        /** What 0.1 inch is in units of EasyEDA. */
        const val GRID = 10.0
        const val PIN_TYPE = 2
        const val PIN_AT = 4
        const val PIN_TURN = 6
        const val QUARTER = 90.0
        const val ROUND = 3
        const val WIDTH = 5
        const val FILL = 3
        const val TEXT_TURN = 4
        const val TEXT_SIZE = 7
        const val TEXT = 12
        const val USUAL_POINTS = 7.0
        val TURNS = listOf(PinDirection.LEFT, PinDirection.DOWN, PinDirection.RIGHT, PinDirection.UP)
        val TYPES = mapOf(1 to PinType.INPUT, 2 to PinType.OUTPUT, 3 to PinType.BIDIRECTIONAL, 4 to PinType.POWER_INPUT)
        val LINES = mapOf("1" to LineStyle.DASH, "2" to LineStyle.DOT)
        val ALIGNS = mapOf("start" to HorizontalAlign.LEFT, "middle" to HorizontalAlign.CENTER, "end" to HorizontalAlign.RIGHT)
    }
}

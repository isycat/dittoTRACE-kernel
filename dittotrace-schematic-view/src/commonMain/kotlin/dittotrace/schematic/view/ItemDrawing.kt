package dittotrace.schematic.view

import dittotrace.drawing.Color
import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.FontSource
import dittotrace.drawing.Graphic
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.LineEnding
import dittotrace.drawing.RunStyle
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.drawing.VerticalAlign
import dittotrace.drawing.box
import dittotrace.drawing.textBox
import dittotrace.drawing.wrapped
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.PointList
import dittotrace.geometry.Polyline
import dittotrace.geometry.rotated
import dittotrace.maths.rounded
import dittotrace.model.LibraryId
import dittotrace.model.StackedPins
import dittotrace.schematic.Attributes
import dittotrace.schematic.BusEntry
import dittotrace.schematic.Drawing
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Group
import dittotrace.schematic.Junction
import dittotrace.schematic.Label
import dittotrace.schematic.LabelShape
import dittotrace.schematic.LibraryGraphic
import dittotrace.schematic.LibraryItem
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.LibraryText
import dittotrace.schematic.LibraryTextBox
import dittotrace.schematic.Line
import dittotrace.schematic.NoConnect
import dittotrace.schematic.Note
import dittotrace.schematic.Picture
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PowerScope
import dittotrace.schematic.RuleArea
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetPin
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolOrientation
import dittotrace.schematic.TableCell
import dittotrace.schematic.TextBox
import dittotrace.schematic.TextBoxContent
import dittotrace.schematic.TextOwner
import dittotrace.schematic.TextTable
import dittotrace.schematic.body
import dittotrace.schematic.extent
import dittotrace.schematic.fieldExtent
import dittotrace.schematic.isUpright
import dittotrace.schematic.outline
import dittotrace.schematic.padOf
import dittotrace.schematic.pinMap
import dittotrace.schematic.placed
import dittotrace.schematic.textShift
import dittotrace.schematic.turned
import dittotrace.schematic.variantOf

/** What the item of [handle] is drawn with, what lies below first. Lines that take their width from the design have it. */
fun SheetView.drawn(handle: Int): List<Drawn> = drawn(file.items[handle], handle)

private fun SheetView.drawn(item: SchematicItem, handle: Int): List<Drawn> = when (item) {
    is Symbol -> SymbolDrawing(this, PlacedSymbol(place, item)).drawn()
    is Sheet -> drawnSheet(item)
    else -> Sketch().also { it.draw(item, handle, this) }.parts
}

private fun Sketch.draw(item: SchematicItem, handle: Int, view: SheetView) {
    val pens = view.pens
    when (item) {
        is Line -> drawLine(item, handle, view)
        is Junction -> if (pens.style.junctionScale > 0 || item.diameter != 0) {
            val color = if (item.color == Color.UNSPECIFIED) pens.color(item.id) else item.color
            area(Layer.JUNCTION, Figure.Circle(item.at, pens.radius(item)), color)
        }
        is NoConnect -> drawCross(Layer.NO_CONNECT, item.at, pens.cross, Stroke(pens.style.lineWidth))
        is BusEntry -> {
            val layer = if (item.joinsBuses) Layer.BUS else Layer.WIRE
            line(layer, item.at, item.end, pens.inked(item.stroke, item.id, pens.of(item)))
        }
        is Drawing -> drawGraphic(Layer.NOTE, Layer.NOTE_BACKGROUND, pens.of(item.graphic))
        is RuleArea -> drawGraphic(Layer.RULE_AREA, Layer.NOTE_BACKGROUND, pens.of(item.graphic))
        is Picture -> parts += Drawn.Picture(item, item.size)
        is Note -> {
            val shown = view.texts.shown(item.content.text, TextOwner.OfSheet(view.place))
            text(Layer.NOTE, shown, item.at + noteShift(shown, item.content.format, view.texts.fonts), item.content.format.inked(pens))
        }
        is TextBox -> drawBox(item.box, view)
        is TextTable -> drawTable(item, view)
        is Label -> drawLabel(item, view)
        is Symbol, is Sheet, is Group -> Unit
    }
}

/** Notes stand a little above their point, so that they do not touch a line there, and those with outlines level with the others. */
private fun noteShift(shown: String, format: TextFormat, fonts: FontSource): Point {
    if (format.font(fonts).isStroke) return NOTE_SHIFT
    val excess = textBox(shown, Point.ZERO, format, fonts, line = 0).height - format.size.y
    return NOTE_SHIFT + Point(0, -(excess * OUTLINE_LIFT).rounded()).rotated(format.angle)
}

private val NOTE_SHIFT = Point(0, -2500)
private const val OUTLINE_LIFT = 0.4

private fun TextFormat.inked(pens: Pens) = copy(thickness = penWidth(pens.style.lineWidth))

private fun Sketch.drawCross(layer: Layer, at: Point, reach: Int, pen: Stroke) {
    line(layer, at + Point(-reach, -reach), at + Point(reach, reach), pen)
    line(layer, at + Point(-reach, reach), at + Point(reach, -reach), pen)
}

/** Draws the inside of [graphic] on [background] where that has the colour of its own or of the background, and the rest on [layer]. */
private fun Sketch.drawGraphic(layer: Layer, background: Layer, graphic: Graphic) {
    val isBelow = graphic.fill.kind != Fill.Kind.NONE && graphic.fill.kind != Fill.Kind.OUTLINE
    if (!isBelow) {
        add(layer, graphic)
        return
    }
    val ends = graphic.copy(startEnding = LineEnding.NONE, endEnding = LineEnding.NONE)
    add(background, ends.copy(stroke = graphic.stroke.copy(width = -1)))
    if (graphic.stroke.width >= 0) add(layer, graphic.copy(fill = Fill.NONE))
}

private fun Sketch.drawLine(line: Line, handle: Int, view: SheetView) {
    if (line.kind == Line.Kind.NOTE) {
        add(Layer.NOTE, line.graphic.copy(stroke = line.stroke.copy(width = view.pens.of(line))))
        return
    }
    val stroke = view.pens.inked(line.stroke, line.id, view.pens.of(line))
    val layer = if (line.kind == Line.Kind.BUS) Layer.BUS else Layer.WIRE
    var from = line.start
    val style = view.pens.style
    if (style.hopScale > 0) {
        for (hop in view.hops(line, handle, (style.lineWidth * style.hopScale))) {
            line(layer, from, hop.start, stroke)
            add(layer, Figure.Arc.through(hop.start, hop.mid, hop.end), stroke)
            from = hop.end
        }
    }
    line(layer, from, line.end, stroke)
}

private fun Sketch.drawBox(
    box: TextBoxContent,
    view: SheetView,
    hasFrame: Boolean = true,
    layer: Layer = Layer.NOTE,
    below: Layer = Layer.NOTE_BACKGROUND,
    owner: TextOwner = TextOwner.OfSheet(view.place),
) {
    val frame = Figure.Rectangle(box.box.origin, box.box.end)
    if (box.fill.kind != Fill.Kind.NONE) add(below, frame, Stroke(width = -1), box.fill)
    val text = view.texts.shown(box.content.text, owner)
    text(layer, box.wrapped(text, view.texts.fonts), box.textPlace, box.content.format.inked(view.pens))
    if (hasFrame && box.stroke.width >= 0) add(layer, frame, box.stroke.copy(width = view.pens.of(box.stroke)))
}

/** The [text] broken into the lines that it is written in to stay in the box. */
fun TextBoxContent.wrapped(text: String, fonts: FontSource = FontSource.NONE): String {
    val format = content.format
    val width = if (format.isUpright) {
        box.height.toInt() - margins.top - margins.bottom
    } else {
        box.width.toInt() - margins.left - margins.right
    }
    return format.font(fonts).wrapped(text, width, format.size, format.penWidth(), RunStyle(format.isItalic, format.isBold))
}

/** The height that a box needs for its text, or the width where that stands. A box without a text needs none. */
fun TextBoxContent.leastSize(shown: String, fonts: FontSource = FontSource.NONE): Point {
    if (content.text.isEmpty()) return Point.ZERO
    val height = textBox(wrapped(shown, fonts), Point.ZERO, content.format, fonts).height.toInt()
    return if (content.format.isUpright) {
        Point(height + margins.left + margins.right, 0)
    } else {
        Point(0, height + margins.top + margins.bottom)
    }
}

/** The point that the text of the box is written from. */
internal val TextBoxContent.textPlace: Point
    get() {
        val (left, top) = box.origin
        val (right, bottom) = box.end
        val format = content.format
        return if (format.isUpright) {
            val x = when (format.vertical) {
                VerticalAlign.TOP -> left + margins.left
                VerticalAlign.CENTER -> middle(left, right)
                VerticalAlign.BOTTOM -> right - margins.right
            }
            val y = when (format.horizontal) {
                HorizontalAlign.LEFT -> bottom - margins.bottom
                HorizontalAlign.CENTER -> middle(top, bottom)
                HorizontalAlign.RIGHT -> top + margins.top
            }
            Point(x, y)
        } else {
            val x = when (format.horizontal) {
                HorizontalAlign.LEFT -> left + margins.left
                HorizontalAlign.CENTER -> middle(left, right)
                HorizontalAlign.RIGHT -> right - margins.right
            }
            val y = when (format.vertical) {
                VerticalAlign.TOP -> top + margins.top
                VerticalAlign.CENTER -> middle(top, bottom)
                VerticalAlign.BOTTOM -> bottom - margins.bottom
            }
            Point(x, y)
        }
    }

private fun middle(a: Int, b: Int) = ((a.toLong() + b) / 2).toInt()

private fun Sketch.drawTable(table: TextTable, view: SheetView) {
    if (table.cells.isEmpty()) return
    table.cells.forEachIndexed { i, cell ->
        val owner = TextOwner.OfCell(view.place, table, i / table.columnCount, i % table.columnCount)
        if (cell.columnSpan > 0 && cell.rowSpan > 0) drawBox(cell.box, view, hasFrame = false, owner = owner)
    }
    val border = table.border.copy(width = view.pens.of(table.border))
    val separator = table.separators.copy(width = view.pens.of(table.separators))
    for (i in table.cells.indices) drawCellLines(table, i / table.columnCount, i % table.columnCount, border, separator)
    if (table.hasBorder && table.border.width >= 0) {
        val box = table.box
        add(Layer.NOTE, Figure.Rectangle(box.origin, box.end), border)
    }
}

/** The lines on the right of a cell and below it, where another one follows. */
private fun Sketch.drawCellLines(table: TextTable, row: Int, column: Int, border: Stroke, separator: Stroke) {
    val cell = table.cell(row, column)
    // The corners from the first one along the way the text of the cell reads and on around it.
    val angle = if (table.isUpright) SymbolOrientation.TURN_90 else SymbolOrientation.TURN_0
    val a = angle.undo(cell.box.start)
    val b = angle.undo(cell.box.end)
    val corner = angle.apply(b)
    val isHeader = row == 0 && table.hasHeaderLine
    val hasRight = endsBefore(table.columnCount, column, cell.columnSpan)
    val hasBelow = endsBefore(table.rowCount, row, cell.rowSpan)
    if (hasRight && (isHeader || table.hasColumnLines)) {
        line(Layer.NOTE, angle.apply(Point(b.x, a.y)), corner, if (isHeader) border else separator)
    }
    if (hasBelow && (isHeader || table.hasRowLines)) {
        line(Layer.NOTE, corner, angle.apply(Point(a.x, b.y)), if (isHeader) border else separator)
    }
}

/** Whether a cell at [at] over [span] columns or rows is shown and has others of the [count] after it. */
private fun endsBefore(count: Int, at: Int, span: Int): Boolean = at < count - 1 && span != 0 && at + span != count

private fun Sketch.drawLabel(label: Label, view: SheetView) {
    val layer = when (label.kind) {
        Label.Kind.LOCAL -> Layer.LOCAL_LABEL
        Label.Kind.GLOBAL -> Layer.GLOBAL_LABEL
        Label.Kind.HIERARCHICAL -> Layer.HIERARCHICAL_LABEL
        Label.Kind.DIRECTIVE -> Layer.DIRECTIVE_LABEL
    }
    val owner = TextOwner.OfLabel(view.place, label)
    val shown = view.texts.shown(label.text, owner)
    drawFlag(layer, label, shown, view)
    if (label.kind != Label.Kind.DIRECTIVE) drawText(layer, label, shown, view)
    val shift = if (label.kind == Label.Kind.GLOBAL || label.kind == Label.Kind.LOCAL) label.textShift(view.pens.style) else Point.ZERO
    for (field in label.fields) {
        if (!field.isVisible || field.text.isEmpty()) continue
        val on = if (field.kind == FieldKind.INTERSHEET_REFERENCES) Layer.PAGE_REFERENCES else Layer.FIELD
        drawField(on, field, view.texts.shown(field.text, owner), SymbolOrientation.TURN_0, view, shift)
    }
}

private fun Sketch.drawText(layer: Layer, label: Label, shown: String, view: SheetView) = text(
    layer,
    shown,
    label.at + label.textShift(view.pens.style),
    label.content.format.inked(view.pens).copy(color = view.colorOf(label)),
)

/** The colour of a label: its own, or that of its net. */
private fun SheetView.colorOf(label: Label): Color {
    val own = label.content.format.color
    return if (own == Color.UNSPECIFIED) pens.color(label.id) else own
}

private fun Sketch.drawFlag(layer: Layer, label: Label, shown: String, view: SheetView) {
    val pen = Stroke(label.content.format.penWidth(view.pens.style.lineWidth), color = view.colorOf(label))
    val width = textBox(shown, Point.ZERO, label.content.format, view.texts.fonts).width.toInt()
    val corners = label.outline(view.pens.style, width)
    if (corners.isEmpty()) return
    if (label.kind == Label.Kind.DIRECTIVE && (label.shape == LabelShape.DOT || label.shape == LabelShape.ROUND)) {
        line(layer, corners[0], corners[1], pen)
        val fill = if (label.shape == LabelShape.DOT) Fill(Fill.Kind.OUTLINE) else Fill.NONE
        add(layer, Figure.Circle(corners[2], corners[1]), pen, fill)
    } else {
        add(layer, Figure.Polygon(Polyline(PointList.of(corners.dropLastWhile { it == corners.first() }), closed = true)), pen)
    }
}

/** Draws a field that shows [shown] about the middle of its box. */
private fun Sketch.drawField(
    layer: Layer,
    field: Field,
    shown: String,
    by: SymbolOrientation,
    view: SheetView,
    shift: Point = Point.ZERO,
) {
    val box = fieldExtent(field, shown, by, view.texts.fonts)
    if (box.isEmpty) return
    val format = field.content.format
    val isUpright = format.isUpright != by.isSideways
    val shownFormat = format.inked(view.pens).copy(
        angle = if (isUpright) Angle.QUARTER else Angle.ZERO,
        horizontal = HorizontalAlign.CENTER,
        vertical = VerticalAlign.CENTER,
        isMirrored = false,
    )
    text(layer, if (field.isNameShown) "${field.name}: $shown" else shown, box.center + shift, shownFormat)
}

private fun SheetView.drawnSheet(sheet: Sheet): List<Drawn> {
    val inner = checkNotNull(schematic.hierarchy[place.path + sheet.id]) { "the sheet is not on this one" }
    val attributes = texts.symbols.attributes(inner)
    val sketch = Sketch(attributes.isNotFitted)
    val frame = Figure.Rectangle(sheet.box.origin, sheet.box.end)
    sketch.add(Layer.SHEET_BACKGROUND, frame, Stroke(width = -1), Fill(Fill.Kind.COLOR, sheet.background))
    val width = if (sheet.borderWidth > 0) sheet.borderWidth else pens.style.lineWidth
    sketch.add(Layer.SHEET, frame, Stroke(width, color = sheet.borderColor))
    for (field in sheet.fields) {
        if (!field.isVisible) continue
        val layer = when (field.kind) {
            FieldKind.SHEET_NAME -> Layer.SHEET_NAME
            FieldKind.SHEET_FILE -> Layer.SHEET_FILE
            else -> Layer.SHEET_FIELD
        }
        sketch.drawField(layer, field, texts.shown(inner, field), SymbolOrientation.TURN_0, this)
    }
    for (pin in sheet.pins) sketch.drawPin(pin, inner, this)
    sketch.drawMarks(attributes, sheet.box, boxOf(sheet), pens.style.marksNotFitted)
    return sketch.parts
}

private fun SheetView.boxOf(item: SchematicItem) = texts.box(item, place, pens)

/** A pin of a sheet looks like the label that it goes to, seen from the other side. */
private fun Sketch.drawPin(pin: SheetPin, on: SheetPlace, view: SheetView) {
    val shape = when (pin.shape) {
        LabelShape.INPUT -> LabelShape.OUTPUT
        LabelShape.OUTPUT -> LabelShape.INPUT
        else -> pin.shape
    }
    val content = pin.content.copy(format = pin.side.spin.applyTo(pin.content.format))
    val label = Label(pin.id, Label.Kind.HIERARCHICAL, content, pin.at, shape)
    val shown = view.texts.shown(pin.name, TextOwner.OfSheetPin(on, pin))
    drawFlag(Layer.SHEET_PIN, label, shown, view)
    drawText(Layer.SHEET_PIN, label, shown, view)
}

/** Marks something that is not fitted by a cross over [body] and beyond, and something that is not simulated by a frame. */
private fun Sketch.drawMarks(attributes: Attributes, body: Box, all: Box, marksNotFitted: Boolean) {
    if (attributes.isNotFitted && marksNotFitted) {
        val across = maxOf(body.left - all.left, all.right - body.right).toDouble()
        val down = maxOf(body.top - all.top, all.bottom - body.bottom).toDouble()
        val x = maxOf(across * PIN_SHARE, down * OTHER_SHARE)
        val y = maxOf(down * PIN_SHARE, x * OTHER_SHARE)
        val left = body.left - x.rounded()
        val right = body.right + x.rounded()
        val top = body.top - y.rounded()
        val bottom = body.bottom + y.rounded()
        val pen = Stroke(CROSS_PEN)
        line(Layer.NOT_FITTED, Point(left, top), Point(right, bottom), pen)
        line(Layer.NOT_FITTED, Point(right, top), Point(left, bottom), pen)
    }
    if (attributes.isExcludedFromSimulation) {
        val pen = NOT_SIMULATED_PEN
        val frame = body.inflated(pen / 2)
        add(Layer.NOT_SIMULATED, Figure.Rectangle(frame.origin, frame.end), Stroke(pen))
        val reach = 2 * pen
        val center = frame.end + Point(reach + pen, -reach)
        add(Layer.NOT_SIMULATED, Figure.Circle(center, reach), Stroke(pen))
        val wave = Figure.Bezier(
            center + Point(-reach, 0),
            center + Point(0, reach),
            center + Point(0, -reach),
            center + Point(reach, 0),
        )
        add(Layer.NOT_SIMULATED, wave, Stroke(pen))
    }
}

/** How far the cross goes along the pins that stick out, and along the other way as a share of that. */
private const val PIN_SHARE = 0.6
private const val OTHER_SHARE = 0.3
private const val CROSS_PEN = 18 * MIL
private const val NOT_SIMULATED_PEN = 25 * MIL

/** The pins that show of [symbol], on this sheet or as if it were there, as they are drawn. */
fun SheetView.pinsOf(symbol: Symbol): List<PinLayout> = SymbolDrawing(this, PlacedSymbol(place, symbol)).pins()

/** What a symbol is drawn with, by the use and the number that each of its pins has here. */
internal class SymbolDrawing(private val view: SheetView, private val symbol: PlacedSymbol) {
    private val symbols = view.texts.symbols
    private val owner = TextOwner.OfSymbol(symbol)
    private val placed = symbol.symbol
    private val attributes = symbols.attributes(symbol)
    private val own = symbols.drawn(symbol)
    private val library = symbols.substitute(symbol) ?: own
    private val pens = view.pens
    private val sketch = Sketch(attributes.isNotFitted)

    fun drawn(): List<Drawn> {
        if (library == null) drawMissing() else drawItems(library)
        for (field in placed.fields) if (field.isVisible) drawField(field)
        drawMarks()
        return sketch.parts
    }

    private fun drawMissing() {
        val frame = Figure.Rectangle(placed.at - Point(MISSING, MISSING), placed.at + Point(MISSING, MISSING))
        sketch.add(Layer.SYMBOL, frame, Stroke(pens.style.lineWidth))
        sketch.text(Layer.SYMBOL, "??", placed.at, TextFormat(Point(MISSING_TEXT, MISSING_TEXT)).inked(pens))
    }

    /** The body style there is something of: a symbol that stands in for another may lack that chosen for it. */
    private fun items(library: LibrarySymbol): List<LibraryItem> =
        library.items(placed.unit, placed.bodyStyle).ifEmpty { library.items(placed.unit, 1) }

    private fun layout(pin: LibraryPin, style: PinStyle) = PinLayout(
        used(pin.placed(placed.orientation, placed.at) as LibraryPin),
        style,
        pin.direction.swapsSides(placed.orientation),
    )

    /** The pins that show, as they are drawn. */
    fun pins(): List<PinLayout> {
        if (library == null) return emptyList()
        val style = PinStyle.of(library, pens.style)
        return items(library).filterIsInstance<LibraryPin>().filter { it.isVisible && !it.isPrivate }.map { layout(it, style) }
    }

    /** The box of all that the symbol is drawn with. */
    fun box(): Box {
        drawMarks()
        val marks = sketch.parts.fold(Box.EMPTY) { box, part -> if (part is Drawn.Shape) box.merged(part.graphic.box) else box }
        return pins().fold(view.texts.extent(symbol).merged(marks)) { box, pin -> box.merged(pin.box()) }
            .inflated(pens.style.lineWidth / 2)
    }

    private fun drawMarks() =
        sketch.drawMarks(attributes, symbols.body(symbol, withPins = false), symbols.body(symbol), pens.style.marksNotFitted)

    private fun drawItems(library: LibrarySymbol) {
        val style = PinStyle.of(library, pens.style)
        for (item in items(library)) {
            if (item.isPrivate) continue
            if (item is LibraryPin) {
                if (item.isVisible) layout(item, style).drawOn(sketch)
                continue
            }
            when (val shown = item.placed(placed.orientation, placed.at)) {
                is LibraryGraphic -> sketch.drawGraphic(Layer.SYMBOL, Layer.SYMBOL_BACKGROUND, pens.of(shown.graphic))
                is LibraryText -> drawText(shown.content, shown.at)
                is LibraryTextBox -> drawBox(shown.box)
                is LibraryPin -> Unit
            }
        }
    }

    private fun drawText(content: StyledText, at: Point) =
        sketch.text(Layer.SYMBOL, view.texts.shown(content.text, owner), at, content.format.inked(pens))

    private fun drawBox(box: TextBoxContent) {
        val frame = Figure.Rectangle(box.box.origin, box.box.end)
        if (box.fill.kind != Fill.Kind.NONE) sketch.add(Layer.SYMBOL_BACKGROUND, frame, Stroke(width = -1), box.fill)
        drawText(box.content.copy(text = box.wrapped(view.texts.shown(box.content.text, owner), view.texts.fonts)), box.textPlace)
        if (box.stroke.width >= 0) sketch.add(Layer.SYMBOL, frame, box.stroke.copy(width = pens.of(box.stroke)))
    }

    /** The pin with the use that is chosen for it and the number of the pad that it goes to. */
    private fun used(pin: LibraryPin): LibraryPin {
        val chosen = placed.pins.find { it.number == pin.number }?.alternate.orEmpty()
        val use = pin.alternates[chosen]
        val pad = if (map == null && choice.edits.isEmpty()) null else choice.padOf(pin.number, map)
        return pin.copy(
            name = view.texts.shown(use?.name ?: pin.name, owner),
            type = use?.type ?: pin.type,
            shape = use?.shape ?: pin.shape,
            number = pad ?: pin.number,
        )
    }

    private val choice = symbols.variantOf(symbol)?.pinMap ?: placed.pinMap
    private val map = placed.field(FieldKind.FOOTPRINT)?.let { LibraryId.parse(view.texts.shown(owner, it)) }
        .let { own?.pinMap(choice, it) }

    private fun drawField(field: Field) {
        val layer = when (field.kind) {
            FieldKind.REFERENCE -> Layer.REFERENCE
            FieldKind.VALUE -> Layer.VALUE
            else -> Layer.FIELD
        }
        val shown = view.texts.shown(owner, field)
        sketch.drawField(layer, field, shown, placed.orientation, view)
        if (field.kind == FieldKind.VALUE && library?.power == PowerScope.LOCAL) {
            val box = fieldExtent(field, shown, placed.orientation, view.texts.fonts)
            if (!box.isEmpty) drawLocalPowerIcon(box, field.content.format.isUpright != placed.orientation.isSideways)
        }
    }

    /** Draws a pin as those on maps are before the name of a net that is known on this sheet only. */
    private fun drawLocalPowerIcon(text: Box, isUpright: Boolean) {
        val size = (if (isUpright) text.width else text.height) / ICON_SHARE
        val at = if (isUpright) {
            Point((text.right - text.width / SIXTH).rounded(), (text.bottom + text.width / 2.0).rounded())
        } else {
            Point((text.left - text.height / 2.0).rounded(), (text.bottom - text.height / SIXTH).rounded())
        }
        val pen = Stroke(maxOf((size / PEN_SHARE).rounded(), 1))
        val right = size / GOLDEN
        fun put(x: Double, y: Double) = Point((x * right).rounded(), (y * size).rounded()).let {
            at + if (isUpright) SymbolOrientation.TURN_90.apply(it) else it
        }
        val tip = put(MIDDLE, 0.0)
        val left = put(0.0, HEAD)
        val end = put(1.0, HEAD)
        sketch.add(Layer.VALUE, Figure.Bezier(tip, put(MIDDLE, SHALLOW), put(0.0, DEEP), left), pen)
        sketch.add(Layer.VALUE, Figure.Bezier(left, put(0.0, TOP), put(1.0, TOP), end), pen)
        sketch.add(Layer.VALUE, Figure.Bezier(end, put(1.0, DEEP), put(MIDDLE, SHALLOW), tip), pen)
        sketch.area(Layer.VALUE, Figure.Circle(put(MIDDLE, HEAD), (size / EYE_SHARE).rounded()))
    }

    private companion object {
        const val MISSING = 200 * MIL
        const val MISSING_TEXT = 150 * MIL
        const val ICON_SHARE = 1.5
        const val SIXTH = 6.0
        const val PEN_SHARE = 10.0
        const val EYE_SHARE = 15.0
        const val GOLDEN = 1.6180339887
        const val HEAD = -2.0 / 3.0
        const val MIDDLE = 0.5
        const val SHALLOW = -0.25
        const val DEEP = -0.4
        const val TOP = -1.15
    }
}

package dittotrace.schematic

import dittotrace.drawing.Fill
import dittotrace.drawing.FontSource
import dittotrace.drawing.Graphic
import dittotrace.drawing.StyledText
import dittotrace.drawing.box
import dittotrace.drawing.textBox
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.rotated

/** The box of the lines a graphic is drawn with. */
private val Graphic.extent: Box get() = figure.box(isFilled = fill.kind != Fill.Kind.NONE).inflated(stroke.width.coerceAtLeast(0) / 2)

/** The box of [shown], written at [at] as [content] is, about that point. */
private fun extentAbout(content: StyledText, shown: String, fonts: FontSource): Box =
    textBox(shown, Point.ZERO, content.format, fonts).rotated(Point.ZERO, content.format.angle)

/** The box of a pin's line and of the mark at its root, without its texts. */
val LibraryPin.extent: Box get() {
    val outer = numberSize / 2
    val inner = if (nameSize != 0) nameSize / 2 else outer
    val inverted = Box(-2 * outer, -outer, 0, outer)
    val low = Box(-2 * outer, -2 * outer, 0, 0)
    val clock = Box(0, -inner, inner, inner)
    val mark = when (shape) {
        PinShape.LINE, PinShape.OUTPUT_LOW -> Box.EMPTY
        PinShape.INVERTED -> inverted
        PinShape.CLOCK -> clock
        PinShape.INVERTED_CLOCK -> inverted.merged(clock)
        PinShape.INPUT_LOW -> low
        PinShape.CLOCK_LOW, PinShape.FALLING_EDGE_CLOCK -> low.merged(clock)
        PinShape.NON_LOGIC -> Box(-outer, -outer, outer, outer)
    }
    val line = Box(0, 0, length, 0).merged(mark.moved(Point(length, 0)))
    val (dx, dy) = direction.step.let { it.x to it.y }
    fun turned(p: Point) = at + Point(p.x * dx - p.y * dy, p.x * dy + p.y * dx)
    return Box.ofCorners(turned(line.origin), turned(line.end)).inflated(1)
}

private fun LibraryItem.extent(withPins: Boolean, fonts: FontSource): Box = when (this) {
    is LibraryGraphic -> graphic.extent
    is LibraryText -> extentAbout(content, content.text, fonts).moved(at)
    is LibraryTextBox -> box.box.inflated(box.stroke.width.coerceAtLeast(0) / 2)
    is LibraryPin -> when {
        !isVisible -> Box.EMPTY
        withPins -> extent
        else -> Box.ofCorners(root, root)
    }
}

/** The box of what one unit of the symbol is drawn from, without its fields. Without pins, it still has the roots of those. */
fun LibrarySymbol.extent(unit: Int, bodyStyle: Int, withPins: Boolean = true, fonts: FontSource = FontSource.NONE): Box =
    items(unit, bodyStyle).filter { !it.isPrivate }.fold(Box.EMPTY) { box, item -> box.merged(item.extent(withPins, fonts)) }

private fun Box.turned(orientation: SymbolOrientation): Box =
    if (isEmpty) this else Box.ofCorners(orientation.apply(origin), orientation.apply(end))

/** The box of a [field] that shows [shown], of a symbol that lies as [orientation] says or of something that cannot be turned. */
fun fieldExtent(
    field: Field,
    shown: String,
    orientation: SymbolOrientation = SymbolOrientation.TURN_0,
    fonts: FontSource = FontSource.NONE,
): Box {
    val text = if (field.isNameShown) "${field.name}: $shown" else shown
    return if (text.isEmpty()) Box.EMPTY else extentAbout(field.content, text, fonts).turned(orientation).moved(field.at)
}

/** The box that stands for a symbol whose library symbol is missing. */
private val MISSING_SYMBOL = Box(-50800, -50800, 50800, 50800)

/** The box of a symbol without its fields. Without pins, it still has the roots of those. */
fun PlacedSymbols.body(it: PlacedSymbol, withPins: Boolean = true): Box {
    val library = substitute(it) ?: drawn(it)
    val body = library?.extent(it.symbol.unit, it.symbol.bodyStyle, withPins, fonts) ?: MISSING_SYMBOL
    return body.turned(it.symbol.orientation).moved(it.symbol.at)
}

/** The box of a symbol with its fields that show. */
fun SchematicTexts.extent(it: PlacedSymbol): Box {
    val owner = TextOwner.OfSymbol(it)
    return it.symbol.fields.filter { field -> field.isVisible }.fold(symbols.body(it)) { box, field ->
        box.merged(fieldExtent(field, shown(owner, field), it.symbol.orientation, fonts))
    }
}

private const val DEFAULT_BORDER = 1524

/** The box of the frame of a sheet. */
val Sheet.frame: Box get() = box.inflated((if (borderWidth > 0) borderWidth else DEFAULT_BORDER) / 2)

/** The box of the sheet that leads to [place], with its fields that show. */
fun SchematicTexts.extent(place: SheetPlace): Box {
    val sheet = place.sheet ?: return Box.EMPTY
    return sheet.fields.filter {
        it.isVisible
    }.fold(sheet.frame) { box, field -> box.merged(fieldExtent(field, shown(place, field), fonts = fonts)) }
}

/** The box of a label at [place] without its fields. */
fun SchematicTexts.body(label: Label, place: SheetPlace): Box {
    val shown = shown(label.text, TextOwner.OfLabel(place, label))
    return label.body(symbols.schematic.settings.style, textBox(shown, label.at, label.content.format, fonts))
}

/** The boxes of the fields of a label at [place] that show, with the numbers they have among its fields. */
fun SchematicTexts.fieldBoxes(label: Label, place: SheetPlace): List<Pair<Int, Box>> {
    val isShifted = label.kind == Label.Kind.LOCAL || label.kind == Label.Kind.GLOBAL
    val shift = if (isShifted) label.textShift(symbols.schematic.settings.style) else Point.ZERO
    return label.fields.withIndex().filter { (_, field) -> field.isVisible && field.text.isNotEmpty() }.map { (i, field) ->
        i to fieldExtent(field, shown(field.text, TextOwner.OfLabel(place, label)), fonts = fonts).moved(shift)
    }
}

/** The box of a pin of a sheet, whose name is written as that of a hierarchical label. */
fun extent(pin: SheetPin, style: DrawingStyle, fonts: FontSource = FontSource.NONE): Box {
    val label = Label(pin.id, Label.Kind.HIERARCHICAL, pin.content.copy(format = pin.side.spin.applyTo(pin.content.format)), pin.at)
    return label.body(style, textBox(pin.name, pin.at, label.content.format, fonts))
}

/** The box of [note] at [place]. */
fun SchematicTexts.extent(note: Note, place: SheetPlace): Box =
    extentAbout(note.content, shown(note.content.text, TextOwner.OfSheet(place)), fonts).moved(note.at)

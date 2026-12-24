package dittotrace.schematic

import dittotrace.drawing.Fill
import dittotrace.drawing.Graphic
import dittotrace.drawing.StyledText
import dittotrace.drawing.box
import dittotrace.drawing.textBox
import dittotrace.geometry.Box
import dittotrace.geometry.Point

/** The box of the lines a graphic is drawn with. */
private val Graphic.extent: Box get() = figure.box(isFilled = fill.kind != Fill.Kind.NONE).inflated(stroke.width.coerceAtLeast(0) / 2)

/** The box of [shown], written at [at] as [content] is, about that point. */
private fun extentAbout(content: StyledText, shown: String): Box =
    textBox(shown, Point.ZERO, content.format).rotated(Point.ZERO, content.format.angle)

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

private fun LibraryItem.extent(withPins: Boolean): Box = when (this) {
    is LibraryGraphic -> graphic.extent
    is LibraryText -> extentAbout(content, content.text).moved(at)
    is LibraryTextBox -> box.box.inflated(box.stroke.width.coerceAtLeast(0) / 2)
    is LibraryPin -> when {
        !isVisible -> Box.EMPTY
        withPins -> extent
        else -> Box.ofCorners(root, root)
    }
}

/** The box of what one unit of the symbol is drawn from, without its fields. Without pins, it still has the roots of those. */
fun LibrarySymbol.extent(unit: Int, bodyStyle: Int, withPins: Boolean = true): Box =
    items(unit, bodyStyle).filter { !it.isPrivate }.fold(Box.EMPTY) { box, item -> box.merged(item.extent(withPins)) }

private fun Box.turned(orientation: SymbolOrientation): Box =
    if (isEmpty) this else Box.ofCorners(orientation.apply(origin), orientation.apply(end))

private fun fieldExtent(field: Field, shown: String, orientation: SymbolOrientation): Box {
    val text = if (field.isNameShown) "${field.name}: $shown" else shown
    return if (text.isEmpty()) Box.EMPTY else extentAbout(field.content, text).turned(orientation).moved(field.at)
}

/** The box of a symbol with its fields that show. */
fun SchematicTexts.extent(it: PlacedSymbol): Box {
    val (at, orientation) = it.symbol.at to it.symbol.orientation
    val body = (symbols.substitute(it) ?: symbols.drawn(it))?.extent(it.symbol.unit, it.symbol.bodyStyle) ?: Box.EMPTY
    val owner = TextOwner.OfSymbol(it)
    return it.symbol.fields.filter { field -> field.isVisible }.fold(body.turned(orientation).moved(at)) { box, field ->
        box.merged(fieldExtent(field, shown(owner, field), orientation))
    }
}

private const val DEFAULT_BORDER = 1524

/** The box of the sheet that leads to [place], with its fields that show. */
fun SchematicTexts.extent(place: SheetPlace): Box {
    val sheet = place.sheet ?: return Box.EMPTY
    val border = if (sheet.borderWidth > 0) sheet.borderWidth else DEFAULT_BORDER
    return sheet.fields.filter { it.isVisible }.fold(sheet.box.inflated(border / 2)) { box, field ->
        box.merged(fieldExtent(field, shown(place, field), SymbolOrientation.TURN_0))
    }
}

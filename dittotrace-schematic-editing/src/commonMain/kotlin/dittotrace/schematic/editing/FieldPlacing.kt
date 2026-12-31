package dittotrace.schematic.editing

import dittotrace.drawing.DrawingSheet
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.VerticalAlign
import dittotrace.drawing.textBox
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.maths.rounded
import dittotrace.schematic.Field
import dittotrace.schematic.Label
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.Line
import dittotrace.schematic.PinDirection
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.Sheet
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolOrientation
import dittotrace.schematic.TextOwner
import dittotrace.schematic.body
import dittotrace.schematic.fieldExtent
import dittotrace.schematic.view.SheetView
import dittotrace.schematic.view.pinsOf
import dittotrace.schematic.withFieldsPlaced

/** How fields are placed: whether they are set to the side that the symbol is on, and whether they go to the usual grid. */
data class FieldPlacing(val setsSides: Boolean = true, val onGrid: Boolean = true, val margins: DrawingSheet.Setup = DrawingSheet.Setup())

private const val MIL = 254
private const val GRID = 50 * MIL

/** The distance of wires side by side. */
private const val WIRE_PITCH = 100 * MIL
private const val GAP_BESIDE = 25 * MIL
private const val GAP_ABOVE = 15 * MIL
private const val LINE_GAP = 15 * MIL

/** By how much wider than high a symbol is whose fields rather go above than beside it. */
private const val WIDE = 3

/**
 * [symbol] with its fields that show one below the other, on the side of it that has the fewest pins. The symbol need not be on
 * the sheet yet. With [avoiding], they stay clear of what else is there, and go between the wires where they cannot.
 */
fun SheetView.withFieldsPlaced(symbol: Symbol, placing: FieldPlacing = FieldPlacing(), avoiding: Boolean = false): Symbol =
    SymbolFields(this, symbol, placing).placed(avoiding)

fun SheetView.withFieldsPlaced(sheet: Sheet): Sheet = sheet.withFieldsPlaced(schematic.settings.style)

fun SheetView.withFieldsPlaced(label: Label): Label {
    val shown = texts.shown(label.text, TextOwner.OfLabel(place, label))
    val body = label.body(schematic.settings.style, textBox(shown, label.at, label.content.format))
    return label.withFieldsPlaced(schematic.settings.style, maxOf(body.width, body.height).toInt())
}

private enum class Side(val step: Point) {
    RIGHT(Point(1, 0)),
    TOP(Point(0, -1)),
    LEFT(Point(-1, 0)),
    BOTTOM(Point(0, 1)),
    ;

    val isBeside: Boolean get() = step.x != 0
}

/** What is in the way of fields. Wires that lie are not as bad as the rest, since a line of text fits between two. */
private enum class Obstacle { NOTHING, LYING_WIRES, ITEMS }

private class SymbolFields(private val view: SheetView, private val symbol: Symbol, private val placing: FieldPlacing) {
    private val symbols = view.texts.symbols
    private val placed = PlacedSymbol(view.place, symbol)
    private val library = symbols.substitute(placed) ?: symbols.drawn(placed)
    private val isPower = library?.isPower == true
    private val body = symbols.body(placed, withPins = false)

    /** The angle that has the texts read from the left. */
    private val angle = if (symbol.orientation.isSideways) Angle.QUARTER else Angle.ZERO

    /** Whether the texts then go to the left of their point where they are set to go to its right. */
    private val isFlipped = symbol.orientation.apply(if (symbol.orientation.isSideways) Point(0, -1) else Point(1, 0)).x < 0

    /** The fields to place, by their numbers. */
    private val fields: List<IndexedValue<Field>> =
        symbol.fields.withIndex().filter { (_, field) -> field.isVisible && field.canAutoplace && field.text.isNotEmpty() }
            .map { (i, field) ->
                IndexedValue(i, field.copy(content = field.content.copy(format = field.content.format.copy(angle = angle))))
            }
    private val sizes: List<Point> = fields.map { (_, field) ->
        val box = fieldExtent(field, view.texts.shown(TextOwner.OfSymbol(placed), field), symbol.orientation)
        if (box.isEmpty) Point.ZERO else box.end - box.origin
    }
    private val width = sizes.maxOfOrNull { it.x } ?: 0
    private val height = sizes.sumOf { pitch(it.y) }

    /** The boxes of the pins on each side. */
    private val pins: Map<Side, List<Box>> = (if (isPower) allPins() else view.pinsOf(symbol).map { it.pin.direction to it.box() })
        .groupBy({ (direction, _) -> direction.side }, { it.second })

    /** Pins of power symbols count even where they are hidden. */
    private fun allPins() = library?.items(symbol.unit, symbol.bodyStyle).orEmpty().filterIsInstance<LibraryPin>().map {
        val step = symbol.orientation.apply(it.direction.step)
        PinDirection.entries.first { way -> way.step == step } to Box.ofCorners(symbol.placed(it.at), symbol.placed(it.root))
    }

    private val PinDirection.side: Side
        get() = when (this) {
            PinDirection.RIGHT -> Side.LEFT
            PinDirection.LEFT -> Side.RIGHT
            PinDirection.UP -> Side.BOTTOM
            PinDirection.DOWN -> Side.TOP
        }

    private fun pinsOn(side: Side) = pins[side].orEmpty().size

    private fun pitch(height: Int) = if (placing.onGrid) height.up(GRID) else height + LINE_GAP

    fun placed(avoiding: Boolean): Symbol {
        if (fields.isEmpty()) return symbol.copy(areFieldsAutoplaced = true)
        val side = side(avoiding)
        var box = place(side)
        val goBetweenWires = avoiding && fitBetweenWires(box, side)?.also { box = it } != null
        val result = symbol.fields.toMutableList()
        var top = box.top
        fields.forEachIndexed { i, (index, field) ->
            val pitch = if (goBetweenWires) WIRE_PITCH else pitch(sizes[i].y)
            val format = field.content.format.let {
                if (placing.setsSides) it.copy(horizontal = align(side), vertical = VerticalAlign.CENTER) else it
            }
            val x = when (if (isFlipped) format.horizontal.flipped else format.horizontal) {
                HorizontalAlign.LEFT -> box.left
                HorizontalAlign.CENTER -> box.center.x
                HorizontalAlign.RIGHT -> box.right
            }
            val text = if (goBetweenWires) pitch / 2 else sizes[i].y
            val at = onGrid(Point(x, top + (pitch - text) / 2 + text / 2), side)
            top += pitch
            result[index] = field.copy(at = at, content = field.content.copy(format = format))
        }
        return symbol.copy(fields = result, areFieldsAutoplaced = true)
    }

    private fun align(side: Side): HorizontalAlign {
        val shown = when {
            pinsOn(side) > 0 -> if (side.isBeside) HorizontalAlign.CENTER else HorizontalAlign.LEFT
            side == Side.RIGHT -> HorizontalAlign.LEFT
            side == Side.LEFT -> HorizontalAlign.RIGHT
            else -> HorizontalAlign.CENTER
        }
        return if (isFlipped) shown.flipped else shown
    }

    /** The next point of the grid away from the symbol. */
    private fun onGrid(p: Point, side: Side): Point = when {
        !placing.onGrid -> p
        side.isBeside -> Point(if (side.step.x > 0) p.x.up(GRID) else p.x.down(GRID), p.y)
        else -> Point(p.x, if (side.step.y > 0) p.y.up(GRID) else p.y.down(GRID))
    }

    /** The box of all fields beside the symbol. Where there are pins on that side, it is beside those as well. */
    private fun place(side: Side): Box {
        val center = body.center + if (side.isBeside) {
            Point(side.step.x * ((body.width.toInt() + width) / 2 + GAP_BESIDE), 0)
        } else {
            Point(0, side.step.y * ((body.height.toInt() + height) / 2 + GAP_ABOVE))
        }
        var x = center.x - width / 2
        var y = center.y - height / 2
        pins[side]?.let { boxes ->
            val all = boxes.fold(Box.EMPTY) { sum, box -> sum.merged(box) }
            if (side.isBeside) y = all.top - (height + 2 * GAP_ABOVE) else x = all.right + 2 * GAP_BESIDE
        }
        return Box(x, y, x + width, y + height)
    }

    /** The sides, the best first where they have as few pins. */
    private fun preferred(): List<Side> = when {
        isPower -> when (symbol.orientation.quarters) {
            0 -> listOf(Side.TOP, Side.BOTTOM, Side.LEFT, Side.RIGHT)
            1 -> listOf(Side.LEFT, Side.RIGHT, Side.TOP, Side.BOTTOM)
            2 -> listOf(Side.BOTTOM, Side.TOP, Side.LEFT, Side.RIGHT)
            else -> listOf(Side.RIGHT, Side.LEFT, Side.TOP, Side.BOTTOM)
        }
        else -> {
            val isMirrored = symbol.orientation == SymbolOrientation.MIRROR_X
            val near = if (isMirrored) Side.LEFT else Side.RIGHT
            val far = if (isMirrored) Side.RIGHT else Side.LEFT
            if (body.width > WIDE * body.height) listOf(Side.TOP, Side.BOTTOM, far, near) else listOf(near, Side.TOP, far, Side.BOTTOM)
        }
    }

    private fun side(avoiding: Boolean): Side {
        val sides = preferred()
        if (!avoiding) return best(sides)
        val obstacles = Side.entries.associateWith(::obstacle)
        val free = sides.filter { obstacles[it] == Obstacle.NOTHING }
        free.firstOrNull { pinsOn(it) == 0 }?.let { return it }
        return best(
            free.ifEmpty { sides.filter { obstacles[it] == Obstacle.LYING_WIRES } }.ifEmpty { sides },
        )
    }

    private fun best(sides: List<Side>): Side = sides.minBy(::pinsOn)

    private val page: Box = view.file.paper.let { paper ->
        val margins = placing.margins
        fun units(millimetres: Double) = (millimetres * UNITS_PER_MILLIMETRE).rounded()
        Box(
            units(margins.leftMargin),
            units(margins.topMargin),
            units(paper.widthInMillimetres - margins.rightMargin),
            units(paper.heightInMillimetres - margins.bottomMargin),
        )
    }

    private fun obstacle(side: Side): Obstacle {
        val box = place(side)
        if (box !in page) return Obstacle.ITEMS
        return obstacles(box).maxOfOrNull { handle ->
            val line = view.file.items[handle] as? Line
            if (line != null && !side.isBeside && line.start.y == line.end.y) Obstacle.LYING_WIRES else Obstacle.ITEMS
        } ?: Obstacle.NOTHING
    }

    /** What else is on the sheet at [box]. */
    private fun obstacles(box: Box): List<Int> = view.near(box).filter { handle ->
        val item = view.file.items[handle]
        item.id != symbol.id && (item !is Symbol || isAt(PlacedSymbol(view.place, item), box))
    }

    private fun isAt(other: PlacedSymbol, box: Box): Boolean {
        if (symbols.body(other).intersects(box)) return true
        val owner = TextOwner.OfSymbol(other)
        return other.symbol.fields.any { field ->
            field.isVisible && field.text.isNotEmpty() &&
                fieldExtent(field, view.texts.shown(owner, field), other.symbol.orientation).intersects(box)
        }
    }

    /** The box moved so that lines of text go between the wires in the way, null where something else is or there is nothing. */
    private fun fitBetweenWires(box: Box, side: Side): Box? {
        if (side.isBeside) return null
        val lines = obstacles(box).map { view.file.items[it] as? Line ?: return null }
        if (lines.isEmpty() || lines.any { it.start.y != it.end.y }) return null
        if (lines.map { it.start.y.mod(WIRE_PITCH) }.distinct().size > 1) return null
        val top = if (side == Side.BOTTOM) box.top.up(WIRE_PITCH) else box.top.down(WIRE_PITCH)
        return Box(box.left, top, box.right, top + fields.size * WIRE_PITCH)
    }

    private companion object {
        const val UNITS_PER_MILLIMETRE = 10_000
    }
}

private fun Int.down(step: Int) = floorDiv(step) * step

private fun Int.up(step: Int) = -(-this).floorDiv(step) * step

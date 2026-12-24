package dittotrace.schematic.view

import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.Stroke
import dittotrace.drawing.TextFormat
import dittotrace.drawing.VerticalAlign
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.maths.rounded
import dittotrace.model.StackedPins
import dittotrace.schematic.DrawingStyle
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.PinDirection
import dittotrace.schematic.PinShape
import dittotrace.schematic.PinType
import dittotrace.schematic.SymbolOrientation
import dittotrace.schematic.turned

/** One thousandth of an inch. */
internal const val MIL = 254

/** How the symbol of a pin says that its pins are to be drawn. */
class PinStyle(val drawing: DrawingStyle, val nameOffset: Int, val showsNames: Boolean, val showsNumbers: Boolean, val tallestName: Int) {
    companion object {
        fun of(symbol: LibrarySymbol, drawing: DrawingStyle): PinStyle = PinStyle(
            drawing,
            symbol.pinNameOffset,
            symbol.showsPinNames,
            symbol.showsPinNumbers,
            symbol.pins.maxOfOrNull { if (it.name.isEmpty()) 0 else it.nameSize } ?: 0,
        )
    }
}

private val PinDirection.first: Point get() = if (step.x == 0) Point(-1, 0) else Point(0, -1)

/** Whether what is above a pin that goes this way in the library, or to its left, is on its other side when turned as [by] says. */
fun PinDirection.swapsSides(by: SymbolOrientation): Boolean = by.apply(first) == -turned(by).first

/**
 * Where the texts of [pin] go, which lies as it is drawn. The name goes above the line or to its left, or beyond its root where
 * the symbol gives it room there, and the number goes above or to the left where the name does not. [hasSidesSwapped] is
 * whether what was above or to the left in the library is now on the other side; numbers in many lines go there with it.
 */
class PinLayout(val pin: LibraryPin, private val style: PinStyle, private val hasSidesSwapped: Boolean = false) {
    private val isUpright = pin.direction == PinDirection.UP || pin.direction == PinDirection.DOWN

    /** Whether the texts read from the root of the pin to its end. */
    private val readsOutward = pin.direction == PinDirection.LEFT || pin.direction == PinDirection.DOWN
    private val pen = style.drawing.lineWidth
    private val gap = (GAP_SHARE * style.drawing.textOffset).rounded() * MIL

    private val hasName = style.showsNames && pin.nameSize > 0 && pin.name.isNotEmpty()
    private val hasNameOutside = hasName && style.nameOffset <= 0
    private val summary = StackSummary.of(pin.number, pin.numberDisplay)
    private val summaryLayout =
        summary?.let { SummaryLayout(it, pin.numberSize, StackIcon.sizeAtNumber(pin), pin.length) }

    private fun penFor(textSize: Int) = minOf(pen, (textSize * WIDEST_PEN).rounded())

    /** The number in the lines it is written in. */
    val numberLines: List<String> = numberLines(pin.number, pin.length, pin.numberSize, pin.numberDisplay)
    private val isList = numberLines.size > 1

    /** Whether the number is below the line or to its right. */
    private val isNumberBelow = hasNameOutside || (isList && hasSidesSwapped)

    /** The place of a point that is [along] from the wired end of the pin towards its root and [down] or to the right of it. */
    private fun place(along: Int, down: Int): Point = pin.at + when (pin.direction) {
        PinDirection.RIGHT -> Point(along, down)
        PinDirection.LEFT -> Point(-along, down)
        PinDirection.UP -> Point(down, -along)
        PinDirection.DOWN -> Point(down, along)
    }

    private fun Box.placed() = Box.ofCorners(place(left, top), place(right, bottom))

    /** [distance] along the way that texts read. */
    private fun reading(distance: Int) = if (isUpright) Point(0, -distance) else Point(distance, 0)

    private fun format(size: Int, side: HorizontalAlign) = TextFormat(
        size = Point(size, size),
        thickness = penFor(size),
        angle = if (isUpright) Angle.QUARTER else Angle.ZERO,
        horizontal = side,
        vertical = VerticalAlign.CENTER,
    )

    private val nameExtent = textExtent(pin.name, pin.nameSize)
    private val numberExtent = when {
        summaryLayout != null -> summaryLayout.extent
        isList -> Point(
            numberLines.maxOf { textExtent(it, pin.numberSize).x } + pin.numberSize / 3 * 4,
            pin.numberSize + (numberLines.size - 1) * lineHeight(pin.numberSize) + pin.numberSize / 3,
        )
        else -> textExtent(numberLines.single(), pin.numberSize)
    }

    private val localNameBox: Box = if (style.showsNames && style.nameOffset > 0) {
        val left = pin.length + style.nameOffset
        Box.ofCenter(Point(left + nameExtent.x / 2, 0), nameExtent.x.toLong(), nameExtent.y.toLong())
    } else {
        Box.ofCenter(Point(pin.length / 2, -nameExtent.y / 2 - gap), nameExtent.x.toLong(), nameExtent.y.toLong())
    }

    /** The box of the name, null where it is not shown. */
    val nameBox: Box? get() = if (hasName) localNameBox.placed() else null

    private val middle = pin.length / 2 - (summaryLayout?.outward ?: 0)

    /** The box of the number and what is beside it, null where that is not shown. */
    val numberBox: Box? get() {
        if (!style.showsNumbers || pin.number.isEmpty()) return null
        val away = numberExtent.y / 2 + gap
        val center = Point(middle, if (isNumberBelow) away else -away)
        return Box.ofCenter(center, numberExtent.x.toLong(), numberExtent.y.toLong()).placed()
    }

    private val numberCenter: Point = run {
        val height = when {
            isList -> numberLines.size * lineHeight(pin.numberSize)
            summaryLayout != null -> maxOf(pin.numberSize, summaryLayout.extent.y)
            else -> pin.numberSize
        }
        val away = height / 2 + gap + TEXT_MARGIN + penFor(pin.numberSize)
        place(middle, if (isNumberBelow) away else -away)
    }

    /** The name as it is drawn, null where it is not shown. */
    val name: Drawn.Text? get() {
        if (!hasName) return null
        if (!hasNameOutside) {
            val side = if (readsOutward) HorizontalAlign.RIGHT else HorizontalAlign.LEFT
            return Drawn.Text(Layer.PIN_NAME, pin.name, place(pin.length + style.nameOffset, 0), format(pin.nameSize, side))
        }
        val format = format(pin.nameSize, HorizontalAlign.CENTER)
        val away = maxOf(style.tallestName, pin.nameSize) / 2 + gap + TEXT_MARGIN + format.thickness
        return Drawn.Text(Layer.PIN_NAME, pin.name, place(pin.length / 2, -away), format)
    }

    /** The number as it is drawn: one text for each line, or the first number and the count of them. */
    val number: List<Drawn.Text> get() {
        fun text(text: String, at: Point, format: TextFormat) = Drawn.Text(Layer.PIN_NUMBER, text, at, format)
        if (!style.showsNumbers) return emptyList()
        if (summaryLayout != null) {
            val format = format(pin.numberSize, HorizontalAlign.LEFT)
            val first = text(numberLines.single(), numberCenter + reading(summaryLayout.firstStart), format)
            val drop = if (isUpright) Point(summaryLayout.countDrop, 0) else Point(0, summaryLayout.countDrop)
            val small = format(summaryLayout.countSize, HorizontalAlign.LEFT)
                .copy(thickness = maxOf(1, (format.thickness.toDouble() * summaryLayout.countSize / maxOf(1, pin.numberSize)).rounded()))
            val count = text(summary?.count.orEmpty(), numberCenter + reading(summaryLayout.countStart) + drop, small)
            return listOf(first, count).filter { it.text.isNotEmpty() }
        }
        val format = format(pin.numberSize, HorizontalAlign.CENTER)
        val height = lineHeight(pin.numberSize)
        val first = -(numberLines.size - 1) * height / 2
        return numberLines.filter { it.isNotEmpty() }.mapIndexed { i, line ->
            val down = first + i * height
            text(line, numberCenter + if (isUpright) Point(down, 0) else Point(0, down), format)
        }
    }

    /** The braces beside a number in many lines, as corners from one end to the other. */
    val braces: List<List<Point>> get() {
        if (!isList || !style.showsNumbers) return emptyList()
        val texts = number
        val size = pin.numberSize
        val width = size / 3
        val from = texts.first().at - (if (isUpright) Point(2 * width, 0) else Point(0, 2 * width))
        val to = texts.last().at
        val away = numberLines.maxOf { textExtent(it, size).x } / 2 + width
        return listOf(-1, 1).map { side ->
            val a = from + reading(side * away)
            val b = to + reading(side * away)
            val near = reading(side * (width / 2))
            val middle = Point((a.x + b.x) / 2, (a.y + b.y) / 2)
            listOf(a, a + near, middle + reading(side * width), b + near, b)
        }
    }

    /** The box of the icon beside the number, null where there is none. */
    val stackIconBox: Box? get() {
        if (summaryLayout == null || !style.showsNumbers) return null
        val center = numberCenter + reading(summaryLayout.iconCenter)
        val extent = StackIcon.extent(StackIcon.sizeAtNumber(pin))
        return if (isUpright) {
            Box.ofCenter(center, extent.y.toLong(), extent.x.toLong())
        } else {
            Box.ofCenter(center, extent.x.toLong(), extent.y.toLong())
        }
    }

    private fun besideName(reach: Int): Point {
        val along = if (style.nameOffset > 0) localNameBox.right + reach else localNameBox.left - reach
        return Point(along, (localNameBox.top + localNameBox.bottom) / 2)
    }

    /** The box of the icon that says that the pin has other uses, null where it has none. */
    val alternatesBox: Box? get() {
        if (!hasName || pin.alternates.isEmpty()) return null
        val size = StackIcon.sizeAtName(pin)
        return Box.ofCenter(besideName(size * 3 / 4), size.toLong(), size.toLong()).placed()
    }

    /** The box of the icon beside the name that says that the pin stands for many, null where it does not or does not say so. */
    val nameIconBox: Box? get() {
        if (!hasName || !pin.showsStackAtName) return null
        val pins = StackedPins.parse(pin.number)
        if (!pins.isValid || pins.count < 2) return null
        val size = StackIcon.sizeAtName(pin)
        val extent = StackIcon.extent(size)
        val reach = if (pin.alternates.isNotEmpty()) size * 7 / 4 else size * 3 / 4
        return Box.ofCenter(besideName(reach), extent.x.toLong(), extent.y.toLong()).placed()
    }

    private val outerMark: Int = if (style.drawing.pinMarkSize > 0) style.drawing.pinMarkSize else pin.numberSize / 2
    private val innerMark: Int = when {
        style.drawing.pinMarkSize > 0 -> style.drawing.pinMarkSize
        pin.nameSize != 0 -> pin.nameSize / 2
        else -> pin.numberSize / 2
    }

    /** The box of what is at the root of the pin, and of the cross at its end where it is not to be connected. */
    private fun markBox(): Box {
        if (pin.type == PinType.NO_CONNECT) return Box(0, 0, 0, 0).inflated(NOT_CONNECTED + pen / 2)
        val outer = outerMark
        val inverted = Box(-2 * outer, -outer, 0, outer)
        val low = Box(-2 * outer, -2 * outer, 0, 0)
        val clock = Box(0, -innerMark, innerMark, innerMark)
        val box = when (pin.shape) {
            PinShape.LINE, PinShape.OUTPUT_LOW -> return Box.EMPTY
            PinShape.INVERTED -> inverted
            PinShape.CLOCK -> clock
            PinShape.INVERTED_CLOCK -> inverted.merged(clock)
            PinShape.INPUT_LOW -> low
            PinShape.CLOCK_LOW, PinShape.FALLING_EDGE_CLOCK -> low.merged(clock)
            PinShape.NON_LOGIC -> Box(-outer, -outer, outer, outer)
        }
        return box.moved(Point(pin.length, 0)).inflated(pen / 2)
    }

    /** The box of the pin with its texts, or of its line and mark alone. */
    fun box(withTexts: Boolean = true): Box {
        val line = Box(0, 0, pin.length, 0).inflated(pen / 2).merged(markBox()).placed()
        val texts = if (withTexts && pin.isVisible) listOf(nameBox, alternatesBox, nameIconBox, numberBox) else emptyList()
        return texts.filterNotNull().fold(line) { sum, box -> sum.merged(box) }.inflated(pen / 2 + 1)
    }

    internal fun drawOn(sketch: Sketch) {
        val pen = Stroke(pen)
        sketch.drawPin(pin, pen, outerMark, innerMark)
        name?.let { name ->
            sketch.text(name.layer, name.text, name.at, name.format)
            alternatesBox?.let { sketch.drawAlternatesIcon(it.center, it.width.toInt(), isUpright) }
            nameIconBox?.let { box ->
                StackIcon.bars(StackIcon.sizeAtName(pin), isUpright, box.center).forEach { sketch.area(Layer.PIN_NAME, it) }
            }
        }
        number.forEach { sketch.text(it.layer, it.text, it.at, it.format) }
        braces.forEach { corners ->
            corners.zipWithNext { a, b -> if (a != b) sketch.line(Layer.PIN_NUMBER, a, b, Stroke(number.first().format.thickness)) }
        }
        stackIconBox?.let { box ->
            StackIcon.bars(StackIcon.sizeAtNumber(pin), isUpright, box.center).forEach { sketch.area(Layer.PIN_NUMBER, it) }
        }
    }

    private companion object {
        /** By how much the texts stand off the line where they stood off their own by all of their height. */
        const val GAP_SHARE = 24
        const val TEXT_MARGIN = 4 * MIL
        const val WIDEST_PEN = 0.18
        const val LINE_PITCH = 1.3

        fun lineHeight(textSize: Int) = (textSize * LINE_PITCH).rounded()
    }
}

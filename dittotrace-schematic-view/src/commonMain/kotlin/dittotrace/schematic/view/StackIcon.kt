package dittotrace.schematic.view

import dittotrace.drawing.StrokeFont
import dittotrace.drawing.extentOf
import dittotrace.drawing.normalPenWidth
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.model.StackedPins
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.PinNumberDisplay

/** 1.5 mm. */
private const val LARGEST_ICON = 15000

/** The parts of the size of an icon. */
private const val THICKNESS = 0.125
private const val PITCH = 0.3
private const val WIDTH = 0.8
private const val DROP = 0.2

/** The icon that stands for the pins at one place: three bars, one above the other in the way the text beside it reads. */
internal object StackIcon {
    private fun thickness(size: Int) = maxOf((size * THICKNESS).toInt(), 1)

    private fun pitch(size: Int) = (size * PITCH).toInt()

    private fun width(size: Int) = (size * WIDTH).toInt()

    fun extent(size: Int): Point = Point(width(size), 2 * pitch(size) + thickness(size))

    fun bars(size: Int, isUpright: Boolean, center: Point = Point.ZERO): List<Box> = (-1..1).map { i ->
        val across = i * pitch(size)
        val long = width(size).toLong()
        val thick = thickness(size).toLong()
        if (isUpright) {
            Box.ofCenter(center + Point(across, 0), thick, long)
        } else {
            Box.ofCenter(center + Point(0, across), long, thick)
        }
    }

    /** The size beside the number of [pin]. */
    fun sizeAtNumber(pin: LibraryPin): Int {
        val text = if (pin.numberSize > 0) pin.numberSize else pin.nameSize
        return minOf(if (text > 0) text else LibraryPin.DEFAULT_TEXT_SIZE, LARGEST_ICON)
    }

    fun sizeAtName(pin: LibraryPin): Int = minOf(pin.nameSize, LARGEST_ICON)
}

/** What stands for the numbers of many pins: the first of them, the icon, and how many there are. */
internal data class StackSummary(val first: String, val count: String) {
    companion object {
        /** Null where [display] or the [number] itself does not ask for one. */
        fun of(number: String, display: PinNumberDisplay): StackSummary? {
            if (display == PinNumberDisplay.ALL || display == PinNumberDisplay.FIRST) return null
            if (!isList(number)) return null
            val pins = StackedPins.parse(number)
            if (!pins.isValid || pins.count < 2) return null
            return when (display) {
                PinNumberDisplay.ICON_ONLY -> StackSummary("", "")
                PinNumberDisplay.FIRST_AND_ICON -> StackSummary(pins.smallest, "")
                else -> StackSummary(pins.smallest, pins.count.toString())
            }
        }
    }
}

private fun isList(number: String) = number.startsWith('[') && number.endsWith(']')

/** Where the parts of a [StackSummary] go, from its middle along the way it reads. */
internal class SummaryLayout(summary: StackSummary, textSize: Int, iconSize: Int, pinLength: Int) {
    val firstStart: Int
    val iconCenter: Int
    val countStart: Int
    val countSize: Int
    val countDrop: Int
    val extent: Point

    /** How far the middle goes out from that of the pin, so that all of it stays clear of the symbol. */
    val outward: Int

    init {
        val icon = StackIcon.extent(iconSize)
        val first = textExtent(summary.first, textSize)
        val small = maxOf(textSize * 3 / 5, 0)
        val count = textExtent(summary.count, small)
        val gap = iconSize / 8
        val firstSpan = if (first.x > 0) first.x + iconSize / 4 else 0
        val hasCount = count.x > 0
        val width = firstSpan + icon.x + if (hasCount) count.x + gap else 0
        countSize = if (hasCount) small else 0
        countDrop = if (hasCount) (textSize * DROP).toInt() else 0
        extent = Point(width, maxOf(maxOf(first.y, icon.y, textSize), if (hasCount) 2 * (countDrop + count.y / 2) else 0))
        firstStart = -width / 2
        iconCenter = firstStart + firstSpan + icon.x / 2
        countStart = firstStart + firstSpan + icon.x + gap
        outward = maxOf((width - pinLength) / 2, 0)
    }
}

internal fun textExtent(text: String, size: Int): Point = if (text.isEmpty() || size <= 0) {
    Point.ZERO
} else {
    StrokeFont.extentOf(text, Point(size, size), normalPenWidth(size), isBold = false, isItalic = false)
}

/** 50 thousandths of an inch. */
private const val LEAST_WIDTH = 12700

/** The lines that the number of a pin is written in: a list that is longer than the pin has a line for each entry. */
internal fun numberLines(number: String, pinLength: Int, textSize: Int, display: PinNumberDisplay): List<String> {
    if (!isList(number)) return listOf(number)
    if (display == PinNumberDisplay.FIRST) {
        val pins = StackedPins.parse(number)
        if (pins.isValid) return listOf(pins.smallest)
    }
    StackSummary.of(number, display)?.let { return listOf(it.first) }
    val entries = StackedPins.entriesToShow(number.substring(1, number.length - 1)).map { it.trim() }
    val line = entries.joinToString(",", "[", "]")
    return if (textExtent(line, textSize).x <= maxOf(pinLength, LEAST_WIDTH)) listOf(line) else entries
}

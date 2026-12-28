package dittotrace.drawing

import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.maths.rounded
import kotlin.math.abs

enum class HorizontalAlign(val sign: Int) {
    LEFT(-1),
    CENTER(0),
    RIGHT(1),
    ;

    val flipped: HorizontalAlign get() = entries[entries.size - 1 - ordinal]
}

enum class VerticalAlign(val sign: Int) {
    TOP(-1),
    CENTER(0),
    BOTTOM(1),
    ;

    val flipped: VerticalAlign get() = entries[entries.size - 1 - ordinal]
}

/** How a text looks. A [face] of null is KiCad's stroke font, and a [thickness] of 0 follows from the size. */
data class TextFormat(
    val size: Point,
    val face: String? = null,
    val thickness: Int = 0,
    val angle: Angle = Angle.ZERO,
    val lineSpacing: Double = 1.0,
    val horizontal: HorizontalAlign = HorizontalAlign.CENTER,
    val vertical: VerticalAlign = VerticalAlign.CENTER,
    val isItalic: Boolean = false,
    val isBold: Boolean = false,
    val color: Color = Color.UNSPECIFIED,
    val isMirrored: Boolean = false,
    val isMultiline: Boolean = true,
    val isKeptUpright: Boolean = false,
) : Comparable<TextFormat> {
    val hasAutomaticThickness: Boolean get() = thickness == 0

    /** Whether the text is drawn with KiCad's stroke font, by its name. */
    val hasStrokeFace: Boolean get() = face == null || face.startsWith(StrokeFont.name)

    fun font(fonts: FontSource): Font = if (hasStrokeFace) StrokeFont else fonts.find(checkNotNull(face), isBold, isItalic) ?: StrokeFont

    /** This with its [thickness] following from the size, or set to what followed for text that is not bold. */
    fun withAutomaticThickness(automatic: Boolean): TextFormat = when (automatic) {
        hasAutomaticThickness -> this
        true -> copy(thickness = 0)
        false -> copy(thickness = normalPenWidth(size.x))
    }

    /** The width of the pen. A text without a thickness that is not bold takes [default], where that is given. */
    fun penWidth(default: Int = 0): Int {
        val width = when {
            thickness > 1 -> if (isBold && hasStrokeFace) (thickness * BOLD_FACTOR).rounded() else thickness
            isBold -> boldPenWidth(size.x)
            default > 1 -> default
            else -> normalPenWidth(size.x)
        }
        return clampedPenWidth(width, size)
    }

    /** This with its [thickness] as it was before older files made it wider for bold text. */
    fun withoutBoldThickness(): TextFormat =
        if (isBold && thickness > 1 && hasStrokeFace) copy(thickness = maxOf(2, (thickness / BOLD_FACTOR).rounded())) else this

    /** This with its [thickness] as older files say it, which is wider for bold text. */
    fun withBoldThickness(): TextFormat =
        if (isBold && thickness > 1 && hasStrokeFace) copy(thickness = (thickness * BOLD_FACTOR).rounded()) else this

    override fun compareTo(other: TextFormat): Int = ORDER.compare(this, other)

    private companion object {
        const val BOLD_FACTOR = 1.6

        val ORDER: Comparator<TextFormat> = compareBy<TextFormat> { it.face.orEmpty() }
            .thenBy { it.size }
            .thenBy { it.thickness }
            .thenBy { it.angle }
            .thenBy { it.lineSpacing }
            .thenBy { it.horizontal }
            .thenBy { it.vertical }
            .thenBy { it.isItalic }
            .thenBy { it.isBold }
            .thenBy { it.color }
            .thenBy { it.isMirrored }
            .thenBy { it.isMultiline }
            .thenBy { it.isKeptUpright }
    }
}

fun normalPenWidth(textSize: Int): Int = (textSize / NORMAL_PENS).rounded()

fun boldPenWidth(textSize: Int): Int = (textSize / BOLD_PENS).rounded()

/** A pen of this [width], or the widest with which text of this [size] can still be read. */
fun clampedPenWidth(width: Int, size: Point): Int = minOf(width, (minOf(abs(size.x), abs(size.y)) * WIDEST_PEN).rounded())

/** How many pens of the usual width are as high as the text. */
private const val NORMAL_PENS = 8.0
private const val BOLD_PENS = 5.0
private const val WIDEST_PEN = 0.25

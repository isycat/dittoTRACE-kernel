package dittotrace.pdf

import dittotrace.drawing.Color
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.RealPoint
import dittotrace.maths.rounded
import dittotrace.model.Bytes
import dittotrace.syntax.ByteSink

/** How a drawing is put on a page. */
data class PdfPlacement(
    /** How many units of the drawing are a millimetre of what is drawn. */
    val unitsPerMillimetre: Double,
    /** How much larger than that it is on the paper. */
    val scale: Double = 1.0,
    /** The point of the drawing that is in the top left corner of the paper, or in the top right one where it is mirrored. */
    val origin: Point = Point.ZERO,
    /** Whether the drawing is seen from behind. */
    val isMirrored: Boolean = false,
)

/** Where a click on a page leads. */
sealed interface PdfTarget {
    data class Web(val address: String) : PdfTarget

    data class Page(val page: PdfPage) : PdfTarget
}

/**
 * One page, whose [size] is in millimetres, drawn from the bottom up. All places and lengths are in units of the drawing, whose y
 * points down.
 */
class PdfPage(size: RealPoint, placement: PdfPlacement) {
    internal class Link(val area: String, val target: PdfTarget)

    internal val width: Double = size.x * POINTS_PER_MILLIMETRE
    internal val height: Double = size.y * POINTS_PER_MILLIMETRE
    internal val words = HiddenWords()
    internal val pictures = ArrayList<Bytes>()
    internal val opacities = ArrayList<Double>()
    internal val links = ArrayList<Link>()

    /** Points of the paper in a unit of the drawing. */
    private val scale get() = POINTS_PER_MILLIMETRE * placement.scale / placement.unitsPerMillimetre
    private val ticks get() = Ticks(placement.origin, placement.unitsPerMillimetre / TICKS_PER_MILLIMETRE)
    private val sink = ByteSink()
    private var color: Color? = null
    private var pen = -1

    /** How all that comes next is put on the page. */
    var placement: PdfPlacement = placement
        set(value) {
            field = value
            sink.ascii("Q\n")
            start()
        }

    init {
        start()
    }

    private fun start() {
        color = null
        pen = -1
        val step = pdfNumber(POINTS_PER_MILLIMETRE * placement.scale / TICKS_PER_MILLIMETRE, STEP_PLACES)
        val (sign, left) = if (placement.isMirrored) "-" to width else "" to 0.0
        sink.ascii("q\n$sign$step 0 0 -$step ${pdfNumber(left)} ${pdfNumber(height)} cm\n1 J 1 j\n")
    }

    /** Draws all that follows in [next]. */
    fun take(next: Color) {
        if (next == color) return
        val rgb = listOf(next.red, next.green, next.blue).joinToString(" ") { pdfNumber(it) }
        sink.ascii("$rgb RG $rgb rg\n")
        val opacity = next.alpha
        if (opacity != (color?.alpha ?: 1.0)) {
            if (opacity !in opacities) opacities += opacity
            sink.ascii("/A${opacities.indexOf(opacity)} gs\n")
        }
        color = next
    }

    /** Draws along [path] with a round pen. A [width] of 0 is the thinnest line that there is. */
    fun stroke(path: PdfPath, width: Int) {
        if (path.isEmpty()) return
        val wanted = ticks.length(width)
        if (wanted != pen) sink.ascii("$wanted w\n")
        pen = wanted
        path.write(sink, ticks)
        sink.ascii("S\n")
    }

    /** Draws a circle, which has no hole where the pen is wider than that would be. Some programs would show one. */
    fun strokeCircle(center: Point, radius: Double, width: Int) {
        val isFull = width >= 2 * radius
        val path = PdfPath().also { it.addCircle(center, if (isFull) radius + width / 2.0 else radius) }
        if (isFull) fill(path) else stroke(path, width)
    }

    /** Fills [path]. Where a part of it is in another, it is a hole. */
    fun fill(path: PdfPath) {
        if (path.isEmpty()) return
        path.write(sink, ticks)
        sink.ascii("f*\n")
    }

    /** Lets readers find, choose and copy [text], which is drawn from [start] on, turned by [angle], and takes [size]. */
    fun writeHidden(text: String, start: Point, size: Point, angle: Angle = Angle.ZERO, isMirrored: Boolean = false) {
        if (text.isBlank() || size.x <= 0 || size.y <= 0) return
        val place = turned(angle, isMirrored) + " ${ticks.x(start)} ${ticks.y(start)}"
        words.write(sink, text, place, Point(ticks.length(size.x), ticks.length(size.y)))
    }

    /** Draws the PNG or JPEG file [content] with its middle at [center], [size] large and turned by [angle]. False if it is neither. */
    fun draw(content: Bytes, center: Point, size: Point, angle: Angle = Angle.ZERO, opacity: Double = 1.0): Boolean {
        if (!content.array.isDrawable()) return false
        if (content !in pictures) pictures += content
        val (across, down) = Point(ticks.length(size.x), ticks.length(size.y))
        sink.ascii("q\n")
        if (opacity < 1.0) {
            if (opacity !in opacities) opacities += opacity
            sink.ascii("/A${opacities.indexOf(opacity)} gs\n")
        }
        sink.ascii("${turned(angle, isMirrored = false)} ${ticks.x(center)} ${ticks.y(center)} cm\n")
        sink.ascii("$across 0 0 $down ${-across / 2} ${-down / 2} cm\n/P${pictures.indexOf(content)} Do\nQ\n")
        return true
    }

    /** Makes a click in [area] lead to [target]. */
    fun link(area: Box, target: PdfTarget) {
        links += Link(placed(area), target)
    }

    /** The directions of a line of text and of its letters, whose y points up. */
    private fun turned(angle: Angle, isMirrored: Boolean): String {
        val (cosine, sine) = angle.direction()
        val sign = if (isMirrored) -1 else 1
        return listOf(sign * cosine, -sign * sine, -sine, -cosine).joinToString(" ") { pdfNumber(it, TURN_PLACES) }
    }

    /** The corners of [area] on the paper. */
    internal fun placed(area: Box): String {
        val left = (area.left.toDouble() - placement.origin.x) * scale
        val right = (area.right.toDouble() - placement.origin.x) * scale
        val across = if (placement.isMirrored) width - right to width - left else left to right
        val bottom = height - (area.bottom.toDouble() - placement.origin.y) * scale
        val top = height - (area.top.toDouble() - placement.origin.y) * scale
        return listOf(across.first, bottom, across.second, top).joinToString(" ") { pdfNumber(it, 2) }
    }

    internal fun content(): ByteArray = sink.toByteArray() + "Q\n".encodeToByteArray()

    private companion object {
        const val POINTS_PER_MILLIMETRE = 72 / 25.4

        /** Lengths in the file are whole numbers of these, which is finer than anything prints. */
        const val TICKS_PER_MILLIMETRE = 10_000
        const val STEP_PLACES = 12
        const val TURN_PLACES = 6
    }
}

/** Turns lengths of a drawing into the whole numbers of the file, of which one is so many [units]. */
internal class Ticks(private val origin: Point, private val units: Double) {
    fun x(p: Point): Int = ((p.x.toDouble() - origin.x) / units).rounded()

    fun y(p: Point): Int = ((p.y.toDouble() - origin.y) / units).rounded()

    fun length(units: Int): Int = (units / this.units).rounded()
}

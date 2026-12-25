package dittotrace.drawing

import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.RealPoint
import dittotrace.geometry.rotated
import dittotrace.maths.rounded
import dittotrace.model.Bytes
import dittotrace.model.Increments

/** The frame about a sheet, its title block and all else that is on every page. Lengths are in millimetres. */
data class DrawingSheet(val items: List<FrameItem> = emptyList(), val setup: Setup = Setup(), val generator: String = "pl_editor") {
    data class Setup(
        val textSize: RealPoint = RealPoint(USUAL_TEXT_SIZE, USUAL_TEXT_SIZE),
        val lineWidth: Double = 0.0,
        val textThickness: Double = 0.0,
        val leftMargin: Double = 10.0,
        val rightMargin: Double = 10.0,
        val topMargin: Double = 10.0,
        val bottomMargin: Double = 10.0,
    )
}

/** Where on the page something is: so far inwards from a [corner] of what the margins leave. */
data class FramePoint(val x: Double = 0.0, val y: Double = 0.0, val corner: Corner = Corner.BOTTOM_RIGHT) {
    enum class Corner(internal val isRight: Boolean, internal val isBottom: Boolean) {
        BOTTOM_RIGHT(true, true),
        TOP_RIGHT(true, false),
        BOTTOM_LEFT(false, true),
        TOP_LEFT(false, false),
    }
}

/** What all items of a drawing sheet have. An item is drawn [count] times, each time a [step] further from its corner. */
data class FrameItemBase(
    val name: String = "",
    val comment: String = "",
    val pages: Pages = Pages.ALL,
    val count: Int = 1,
    val step: RealPoint = RealPoint(0.0, 0.0),
) {
    enum class Pages { ALL, FIRST, OTHERS }

    companion object {
        const val LARGEST_COUNT: Int = 100
    }
}

/** An item of a drawing sheet. A width of 0 is that of the sheet's setup. */
sealed interface FrameItem {
    val base: FrameItemBase
    val at: FramePoint

    data class Line(override val base: FrameItemBase, override val at: FramePoint, val end: FramePoint, val width: Double = 0.0) :
        FrameItem

    data class Rectangle(override val base: FrameItemBase, override val at: FramePoint, val end: FramePoint, val width: Double = 0.0) :
        FrameItem

    /** Filled [outlines], drawn with their corners from [at] on and turned about it. */
    data class Polygons(
        override val base: FrameItemBase,
        override val at: FramePoint,
        val outlines: List<List<RealPoint>>,
        val rotation: Angle = Angle.ZERO,
        val width: Double = 0.0,
    ) : FrameItem

    /** A picture whose middle is at [at]. */
    data class Picture(override val base: FrameItemBase, override val at: FramePoint, val content: Bytes, val scale: Double = 1.0) :
        FrameItem

    /**
     * A text. A length of 0 in [size] is that of the setup. It gets smaller to fit [most], where that is not 0. When it is
     * repeated, the number or letters at its end count up by [labelStep].
     */
    data class Text(
        override val base: FrameItemBase,
        override val at: FramePoint,
        val text: String,
        val size: RealPoint = RealPoint(0.0, 0.0),
        val thickness: Double = 0.0,
        val face: String? = null,
        val isBold: Boolean = false,
        val isItalic: Boolean = false,
        val color: Color = Color.UNSPECIFIED,
        val horizontal: HorizontalAlign = HorizontalAlign.LEFT,
        val vertical: VerticalAlign = VerticalAlign.CENTER,
        val rotation: Angle = Angle.ZERO,
        val most: RealPoint = RealPoint(0.0, 0.0),
        val labelStep: Int = 1,
    ) : FrameItem
}

/** What is drawn on a page for one of the times that [item] is on it. */
data class FramePart(val item: FrameItem, val shape: Shape) {
    sealed interface Shape {
        data class Line(val from: Point, val to: Point, val width: Int) : Shape

        data class Rectangle(val from: Point, val to: Point, val width: Int) : Shape

        data class Polygons(val outlines: List<List<Point>>, val width: Int) : Shape

        data class Picture(val at: Point) : Shape

        data class Text(val text: String, val at: Point, val format: TextFormat) : Shape
    }
}

/** A page of [paper], measured in units of which a millimetre has [unitsPerMillimetre]. [defaultPen] stands for widths left at 0. */
class FramePage(
    val paper: Paper,
    val isFirst: Boolean,
    val unitsPerMillimetre: Double,
    val defaultPen: Int = 1,
    val fonts: FontSource = FontSource.NONE,
)

/** What of this sheet is drawn on [page], where [shown] fills in the variables of a text. */
fun DrawingSheet.partsOn(page: FramePage, shown: (String) -> String): List<FramePart> = FrameLayout(setup, page, shown).run {
    items.filter {
        when (it.base.pages) {
            FrameItemBase.Pages.ALL -> true
            FrameItemBase.Pages.FIRST -> page.isFirst
            FrameItemBase.Pages.OTHERS -> !page.isFirst
        }
    }.flatMap(::partsOf)
}

private class FrameLayout(val setup: DrawingSheet.Setup, val page: FramePage, val shown: (String) -> String) {
    val left = setup.leftMargin
    val top = setup.topMargin
    val right = page.paper.widthInMillimetres - setup.rightMargin
    val bottom = page.paper.heightInMillimetres - setup.bottomMargin

    fun partsOf(item: FrameItem): List<FramePart> {
        val shape: (Int) -> FramePart.Shape = when (item) {
            is FrameItem.Line -> { i ->
                FramePart.Shape.Line(units(place(item, item.at, i)), units(place(item, item.end, i)), lineWidth(item.width))
            }
            is FrameItem.Rectangle -> { i ->
                FramePart.Shape.Rectangle(units(place(item, item.at, i)), units(place(item, item.end, i)), lineWidth(item.width))
            }
            is FrameItem.Polygons -> { i -> polygons(item, i) }
            is FrameItem.Picture -> { i -> FramePart.Shape.Picture(units(place(item, item.at, i))) }
            is FrameItem.Text -> text(item)
        }
        val reach = reach(item)
        val area = Area(left, top, right, bottom)
        reach(0).forEach(area::add)
        return (0 until item.base.count).filter { it == 0 || reach(it).all(area::contains) }.map { FramePart(item, shape(it)) }
    }

    /** The points that must be on the page for a repeated item to be drawn. */
    private fun reach(item: FrameItem): (Int) -> List<RealPoint> = when (item) {
        is FrameItem.Line -> { i -> listOf(place(item, item.at, i), place(item, item.end, i)) }
        is FrameItem.Rectangle -> { i -> listOf(place(item, item.at, i), place(item, item.end, i)) }
        is FrameItem.Polygons -> {
            val corners = item.outlines.flatten().map { it.rotated(item.rotation) }
            val ends = if (corners.isEmpty()) {
                listOf(RealPoint(0.0, 0.0))
            } else {
                listOf(
                    RealPoint(corners.minOf { it.x }, corners.minOf { it.y }),
                    RealPoint(corners.maxOf { it.x }, corners.maxOf { it.y }),
                )
            }
            { i -> place(item, item.at, i).let { at -> ends.map { it + at } } }
        }
        is FrameItem.Picture, is FrameItem.Text -> { i -> listOf(place(item, item.at, i)) }
    }

    private fun place(item: FrameItem, point: FramePoint, index: Int): RealPoint {
        val x = point.x + item.base.step.x * index
        val y = point.y + item.base.step.y * index
        return RealPoint(if (point.corner.isRight) right - x else left + x, if (point.corner.isBottom) bottom - y else top + y)
    }

    private fun units(length: Double) = (length * page.unitsPerMillimetre).rounded()

    private fun units(point: RealPoint) = Point(units(point.x), units(point.y))

    private fun lineWidth(width: Double) = units(
        if (width != 0.0) width else setup.lineWidth,
    ).let { if (it == 0) page.defaultPen else it }

    private fun polygons(item: FrameItem.Polygons, index: Int): FramePart.Shape {
        val at = place(item, item.at, index)
        val outlines = item.outlines.map { outline ->
            outline.map {
                val corner = it.rotated(item.rotation) + at
                Point((corner.x * page.unitsPerMillimetre).toInt(), (corner.y * page.unitsPerMillimetre).toInt())
            }
        }
        return FramePart.Shape.Polygons(outlines, units(item.width))
    }

    private fun text(item: FrameItem.Text): (Int) -> FramePart.Shape {
        val lines = withLineBreaks(shown(item.text))
        val thickness = units(if (item.thickness != 0.0) item.thickness else setup.textThickness)
        val plain = TextFormat(
            size = Point.ZERO,
            face = item.face,
            thickness = if (item.isBold) {
                0
            } else if (thickness == 0) {
                page.defaultPen
            } else {
                thickness
            },
            angle = item.rotation,
            horizontal = item.horizontal,
            vertical = item.vertical,
            isItalic = item.isItalic,
            isBold = item.isBold,
            color = item.color,
            isMultiline = '\n' in lines,
        )
        val format = plain.copy(size = units(fittingSize(item, lines, plain)))
        return { i ->
            val label = if (i == 0 || format.isMultiline) lines else shown(LABELS.increment(item.text, i * item.labelStep) ?: item.text)
            FramePart.Shape.Text(label, units(place(item, item.at, i)), format)
        }
    }

    /** The size of the text, made smaller where it takes more whole millimetres than it may. */
    private fun fittingSize(item: FrameItem.Text, text: String, format: TextFormat): RealPoint {
        val size = RealPoint(
            if (item.size.x == 0.0) setup.textSize.x else item.size.x,
            if (item.size.y == 0.0) setup.textSize.y else item.size.y,
        )
        if (item.most.x <= 0.0 && item.most.y <= 0.0) return size
        val fine = format.copy(size = Point((size.x * FINE).rounded(), (size.y * FINE).rounded()), thickness = 0, isMultiline = true)
        val box = textBox(text, Point.ZERO, fine, page.fonts)
        return RealPoint(fitting(size.x, box.width.toDouble(), item.most.x), fitting(size.y, box.height.toDouble(), item.most.y))
    }

    private fun fitting(size: Double, taken: Double, most: Double): Double {
        val whole = (taken / FINE).rounded()
        return if (most > 0.0 && whole > most) size * (most / whole) else size
    }

    /** The text with `\n` made a line break, and a doubled backslash one. */
    private fun withLineBreaks(text: String): String = BREAK.replace(text) { if (it.value == "\\n") "\n" else "\\" }

    private class Area(var left: Double, var top: Double, var right: Double, var bottom: Double) {
        fun add(point: RealPoint) {
            left = minOf(left, point.x)
            right = maxOf(right, point.x)
            top = minOf(top, point.y)
            bottom = maxOf(bottom, point.y)
        }

        fun contains(point: RealPoint) = point.x in left..right && point.y in top..bottom
    }

    private companion object {
        const val FINE = 1000.0
        val BREAK = Regex("""\\[\\n]""")
        val LABELS = Increments(skipsConfusingLetters = false, largestLetters = -1)
    }
}

private const val USUAL_TEXT_SIZE = 1.5

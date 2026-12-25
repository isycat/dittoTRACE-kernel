package dittotrace.schematic

import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.StyledText
import dittotrace.geometry.Point
import dittotrace.geometry.toList
import dittotrace.model.compareNatural
import kotlin.math.abs

/** What a symbol of a library is drawn from. A [unit] or [bodyStyle] of 0 is in all of them. */
sealed interface LibraryItem {
    val unit: Int
    val bodyStyle: Int

    /** Whether it shows only where the symbol is edited. */
    val isPrivate: Boolean
    val properties: Map<String, String>
}

data class LibraryGraphic(
    val graphic: Graphic,
    override val unit: Int = 0,
    override val bodyStyle: Int = 0,
    override val isPrivate: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : LibraryItem

data class LibraryText(
    val content: StyledText,
    val at: Point,
    override val unit: Int = 0,
    override val bodyStyle: Int = 0,
    override val isPrivate: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : LibraryItem

data class LibraryTextBox(
    val box: TextBoxContent,
    override val unit: Int = 0,
    override val bodyStyle: Int = 0,
    override val isPrivate: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : LibraryItem

/** A pin, wired at [at]. */
data class LibraryPin(
    val number: String,
    val name: String,
    val type: PinType,
    val shape: PinShape = PinShape.LINE,
    val at: Point = Point.ZERO,
    val direction: PinDirection = PinDirection.RIGHT,
    val length: Int = DEFAULT_LENGTH,
    val isVisible: Boolean = true,
    val nameSize: Int = DEFAULT_TEXT_SIZE,
    val numberSize: Int = DEFAULT_TEXT_SIZE,
    val numberDisplay: PinNumberDisplay = PinNumberDisplay.ALL,
    val showsStackAtName: Boolean = false,
    val alternates: Map<String, PinAlternate> = emptyMap(),
    override val unit: Int = 0,
    override val bodyStyle: Int = 0,
    override val isPrivate: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : LibraryItem {
    /** Where the pin meets the body of its symbol. */
    val root: Point get() = at + direction.step * length

    companion object {
        const val DEFAULT_LENGTH: Int = 25400
        const val DEFAULT_TEXT_SIZE: Int = 12700
    }
}

/** The order the items of one unit are drawn and written in: it does not depend on the order they were made in. */
internal object LibraryItemOrder : Comparator<LibraryItem> {
    override fun compare(a: LibraryItem, b: LibraryItem): Int {
        val byKind = kindOf(a).compareTo(kindOf(b))
        return when {
            byKind != 0 -> byKind
            a is LibraryGraphic -> GRAPHICS.compare(a, b as LibraryGraphic)
            a is LibraryText -> TEXTS.compare(a, b as LibraryText)
            a is LibraryTextBox -> BOXES.compare(a, b as LibraryTextBox)
            else -> PINS.compare(a as LibraryPin, b as LibraryPin)
        }
    }

    private fun kindOf(item: LibraryItem) = when (item) {
        is LibraryGraphic -> 0
        is LibraryText -> 1
        is LibraryTextBox -> 2
        is LibraryPin -> LAST_KIND
    }

    private val GRAPHICS: Comparator<LibraryGraphic> = compareBy<LibraryGraphic> { it.isPrivate }
        .thenBy { it.graphic.figure.anchor }
        .thenComparator(::compareProperties)
        .thenComparator { a, b -> BY_GRAPHIC.compare(a.graphic, b.graphic) }

    private val TEXTS: Comparator<LibraryText> = compareBy<LibraryText> {
        it.at
    }.thenComparator(::compareProperties).thenBy { it.content.text }

    private val BOXES: Comparator<LibraryTextBox> = compareBy<LibraryTextBox> { it.box.start }
        .thenComparator(::compareProperties)
        .thenBy { it.box.margins.left }
        .thenBy { it.box.margins.top }
        .thenBy { it.box.margins.right }
        .thenBy { it.box.margins.bottom }
        .thenBy { it.box.content.text }

    private val PINS: Comparator<LibraryPin> = compareBy<LibraryPin> { it.isPrivate }
        .thenComparator(::compareProperties)
        .thenComparator { a, b -> compareNatural(a.number, b.number) }
        .thenBy { it.at }
        .thenBy { it.length }
        .thenBy { it.direction }
        .thenBy { it.shape }
        .thenBy { it.type }
        .thenBy { it.isVisible.not() }
        .thenBy { it.numberSize }
        .thenBy { it.nameSize }
        .thenBy { it.numberDisplay }
        .thenBy { it.showsStackAtName }
        .thenBy { it.alternates.size }
        .thenComparator { a, b -> compareAlternates(a.alternates.values.sortedBy { it.name }, b.alternates.values.sortedBy { it.name }) }

    /** Items without properties of their own come first, and of others those whose first property that differs is the later one. */
    private fun compareProperties(a: LibraryItem, b: LibraryItem): Int {
        if (a.properties == b.properties) return 0
        val mine = a.setProperties()
        val theirs = b.setProperties()
        val i = mine.indices.firstOrNull { it >= theirs.size || mine[it] != theirs[it] } ?: return mine.size.compareTo(theirs.size)
        return if (i >= theirs.size) 1 else compareValuesBy(theirs[i], mine[i], { it.first }, { it.second })
    }

    private fun LibraryItem.setProperties() = properties.toList().filter { it.second.isNotEmpty() }.sortedBy { it.first }

    private fun compareAlternates(a: List<PinAlternate>, b: List<PinAlternate>): Int = a.zip(b) { mine, theirs ->
        compareValuesBy(mine, theirs, PinAlternate::name, PinAlternate::type, PinAlternate::shape)
    }.firstOrNull { it != 0 } ?: 0

    /** Points a unit or two apart are taken as one: they come from rounding. */
    private fun compareNear(a: Int, b: Int): Int = if (abs(a - b) > TOLERANCE) a.compareTo(b) else 0

    private fun compareNear(a: Point, b: Point): Int = compareNear(a.x, b.x).let { if (it != 0) it else compareNear(a.y, b.y) }

    private val BY_GRAPHIC = Comparator<Graphic> { a, b -> compareMarks(marksOf(a.figure).take(ENDS), marksOf(b.figure).take(ENDS)) }
        .thenBy { rankOf(it.figure) }
        .thenBy { (it.figure as? Figure.Rectangle)?.cornerRadius ?: 0 }
        .thenBy { marksOf(it.figure).size }
        .thenComparator { a, b -> compareMarks(marksOf(a.figure), marksOf(b.figure)) }
        .thenComparator { a, b -> compareNear(a.stroke.width, b.stroke.width) }
        .thenBy { it.stroke.style }
        .thenBy { it.fill.kind }

    private fun compareMarks(a: List<Point>, b: List<Point>): Int =
        a.indices.firstNotNullOfOrNull { i -> compareNear(a[i], b[i]).takeIf { it != 0 } } ?: 0

    private fun rankOf(figure: Figure): Int = FIGURE_ORDER.indexOf(figure::class).let {
        if (figure is Figure.Ellipse &&
            figure.isArc
        ) {
            it + 1
        } else {
            it
        }
    }

    /** The points that tell two figures of a kind apart, the two that tell any two apart first. */
    private fun marksOf(figure: Figure): List<Point> = when (figure) {
        is Figure.Segment -> listOf(figure.start, figure.end)
        is Figure.Rectangle -> listOf(figure.start, figure.end)
        is Figure.Circle -> listOf(figure.center, figure.edge)
        is Figure.Arc -> listOf(figure.start, figure.end, figure.mid)
        is Figure.Bezier -> listOf(figure.start, figure.end, figure.startControl, figure.endControl)
        is Figure.Polygon -> listOf(Point.ZERO, Point.ZERO) + figure.line.points.toList()
        is Figure.Ellipse -> listOf(
            figure.center,
            figure.center,
            Point(figure.majorRadius, figure.minorRadius),
            Point(figure.rotation.tenths, 0),
            Point(figure.startAngle?.tenths ?: 0, figure.endAngle?.tenths ?: 0),
        )
    }

    private const val ENDS = 2
    private const val TOLERANCE = 2

    private const val LAST_KIND = 3
    private val FIGURE_ORDER = listOf(
        Figure.Segment::class,
        Figure.Rectangle::class,
        Figure.Arc::class,
        Figure.Circle::class,
        Figure.Polygon::class,
        Figure.Bezier::class,
        Figure.Ellipse::class,
    )
}

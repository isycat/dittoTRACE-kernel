package dittotrace.board.handles

import dittotrace.board.Barcode
import dittotrace.board.BoardItem
import dittotrace.board.BoardTextBox
import dittotrace.board.moved
import dittotrace.board.view.TextBoxForm
import dittotrace.drawing.Figure
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.snapped45

/** The handles that all rectangles have: four corners, the middle, which moves the whole, and the four sides. */
internal open class BoxHandles(
    protected val frame: TurnedBox,
    private val least: Point = Point.ZERO,
    private val isSquare: Boolean = false,
    private val made: (TurnedBox) -> BoardItem,
) : ItemHandles {
    override val all: List<Handle> get() = buildList {
        val corners = frame.corners
        corners.forEachIndexed { i, at -> add(Handle(HandleId(i), at, isPickable = true)) }
        add(Handle(HandleId(CENTER), frame.center))
        if (!isSquare) corners.indices.mapTo(this) { Handle(HandleId(it, isSide = true), side(it)) }
    }

    private fun side(index: Int): Point = frame.corners.let { Segment(it[index], it[(index + 1) % it.size]).center }

    override fun moved(id: HandleId, to: Point): BoardItem = when {
        id.isSide -> made(frame.withSide(id.index, to, least))
        id.index == CENTER -> made(frame.copy(box = frame.box.moved(to - frame.center)))
        isSquare -> made(frame.withCorner(id.index, squarely(id.index, to), least))
        else -> made(frame.withCorner(id.index, to, least))
    }

    /** The point nearest to [to] that a corner of a square can go to while the opposite one stays. */
    private fun squarely(corner: Int, to: Point): Point {
        val fixed = frame.box.corners().toList()[(corner + TurnedBox.CORNERS / 2) % TurnedBox.CORNERS]
        return frame.onBoard(fixed + (frame.upright(to) - fixed).snapped45(diagonalOnly = true))
    }

    override fun shifted(ids: Set<HandleId>, way: Point): BoardItem = made(frame.shifted(ids, way, least))

    protected companion object {
        const val CENTER = 4
    }
}

/** A rectangle also has a handle that rounds its corners, that far left of the upper right corner as their radius is. */
private class RectangleHandles(private val figure: Figure.Rectangle, private val made: (Figure) -> BoardItem) :
    BoxHandles(TurnedBox(figure.box), made = { made(figure.within(it.box)) }) {
    private val box = figure.box

    override val all: List<Handle> get() = super.all.toMutableList().also {
        it.add(RADIUS, Handle(HandleId(RADIUS), Point(box.right - figure.cornerRadius, box.top)))
    }

    override fun moved(id: HandleId, to: Point): BoardItem {
        if (id.isSide || id.index != RADIUS) return super.moved(id, to)
        return made(figure.copy(cornerRadius = (box.right - to.x).coerceIn(0, mostRadius(box))))
    }

    private companion object {
        const val RADIUS = 5
    }
}

internal fun Figure.Rectangle.rectangleHandles(made: (Figure) -> BoardItem): ItemHandles = RectangleHandles(this, made)

private fun mostRadius(box: Box): Int = (minOf(box.width, box.height) / 2).toInt()

/** This rectangle filling [box], its corners in the order they were drawn. */
private fun Figure.Rectangle.within(box: Box): Figure.Rectangle {
    fun corner(isRight: Boolean, isLow: Boolean) = Point(if (isRight) box.right else box.left, if (isLow) box.bottom else box.top)
    return Figure.Rectangle(
        corner(start.x > end.x, start.y > end.y),
        corner(start.x <= end.x, start.y <= end.y),
        minOf(cornerRadius, mostRadius(box)),
    )
}

/** The handles of the frame, which keeps room for the text as [form] has it. None for a frame that is not a rectangle. */
internal fun BoardTextBox.boxHandles(form: TextBoxForm?): ItemHandles? {
    val outline = outline as? Figure.Rectangle ?: return null
    val least = form?.leastSize?.let { Point(0, maxOf(it.x, it.y)) } ?: Point.ZERO
    return BoxHandles(TurnedBox(outline.box, content.format.angle.normalized()), least) { frame ->
        copy(outline = outline.within(frame.box), drawn = null)
    }
}

internal fun Barcode.boxHandles(): ItemHandles {
    val half = Point(size.x / 2, size.y / 2)
    val box = Box(at.x - half.x, at.y - half.y, at.x - half.x + size.x, at.y - half.y + size.y)
    val isSquare = kind == Barcode.Kind.QR || kind == Barcode.Kind.MICRO_QR
    return BoxHandles(TurnedBox(box, angle), isSquare = isSquare) { frame ->
        if (frame.box.width == box.width && frame.box.height == box.height) {
            moved(frame.box.center - box.center)
        } else {
            copy(at = frame.center, size = Point(frame.box.width.toInt(), frame.box.height.toInt()))
        }
    }
}

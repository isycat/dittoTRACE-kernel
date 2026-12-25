package dittotrace.board.handles

import dittotrace.board.Barcode
import dittotrace.board.BoardItem
import dittotrace.board.BoardPicture
import dittotrace.board.BoardShape
import dittotrace.board.BoardTextBox
import dittotrace.board.Dimension
import dittotrace.board.Generator
import dittotrace.board.LocalGrid
import dittotrace.board.Zone
import dittotrace.board.view.Form
import dittotrace.board.view.PictureForm
import dittotrace.board.view.TextBoxForm
import dittotrace.drawing.Figure
import dittotrace.geometry.Point

/** One of the handles of an item: a point, or the side from that point to the next one of its outline. */
data class HandleId(val index: Int, val isSide: Boolean = false) : Comparable<HandleId> {
    override fun compareTo(other: HandleId): Int = compareValuesBy(this, other, { it.isSide }, { it.index })
}

/** A place where an item can be taken hold of. A side is held at its middle. */
data class Handle(
    val id: HandleId,
    val at: Point,
    /** Whether the handle can be moved together with handles of other items. One that moves the whole item or sets a size can not. */
    val isPickable: Boolean = false,
)

/** The handles of one item, and what the item becomes when they are moved. All moves are from where the item is. */
interface ItemHandles {
    val all: List<Handle>

    /** The item with the handle [id] brought to [to], or as near to it as the item can. */
    fun moved(id: HandleId, to: Point): BoardItem

    /** The item with all the handles [ids] moved by [way]. */
    fun shifted(ids: Set<HandleId>, way: Point): BoardItem
}

/** What of an arc stays when one of its handles is moved. */
enum class ArcHold {
    /** The centre. An end sets the radius too. */
    CENTER,

    /** The centre and the radius. */
    CIRCLE,

    /** The other end and the direction of the arc there. When the centre is moved, both ends stay. */
    ENDS,
}

/**
 * The handles of this item, null where it has none. [form] is how the item is drawn, which a text box and a picture need to be given
 * a size.
 */
fun BoardItem.handles(form: Form? = null, hold: ArcHold = ArcHold.CENTER): ItemHandles? = when (this) {
    is BoardShape -> figure.handles(hold) { copy(graphic = graphic.copy(figure = it)) }
    is Zone -> outline?.let { polygon -> OutlineHandles(polygon.contours) { copy(outline = it, isFilled = false, fills = emptyMap()) } }
    is Generator -> stitchedOutline()
    is Dimension -> DimensionHandles(this)
    is BoardTextBox -> boxHandles(form as? TextBoxForm)
    is Barcode -> boxHandles()
    is LocalGrid -> GridHandles(this)
    is BoardPicture -> (form as? PictureForm)?.let { PictureHandles(this, it.size) }
    else -> null
}

private fun Figure.handles(hold: ArcHold, made: (Figure) -> BoardItem): ItemHandles = when (this) {
    is Figure.Rectangle -> rectangleHandles(made)
    is Figure.Polygon -> OutlineHandles(listOf(line)) { made(Figure.Polygon(it.outline)) }
    is Figure.Segment -> SegmentHandles(this, made)
    is Figure.Circle -> CircleHandles(this, made)
    is Figure.Bezier -> BezierHandles(this, made)
    is Figure.Ellipse -> EllipseHandles(this, made)
    is Figure.Arc -> ArcHandles(this, hold, made)
}

/** Handles of a [shape] that are all points and are moved one after the other. */
internal abstract class PointHandles<S>(private val shape: S, private val made: (S) -> BoardItem) : ItemHandles {
    /** The points in order, and whether each can be moved together with others. */
    protected abstract fun S.points(): List<Pair<Point, Boolean>>

    protected abstract fun S.with(index: Int, to: Point): S

    override val all: List<Handle> get() = shape.points().mapIndexed { i, (at, isPickable) -> Handle(HandleId(i), at, isPickable) }

    override fun moved(id: HandleId, to: Point): BoardItem = made(shape.with(id.index, to))

    override fun shifted(ids: Set<HandleId>, way: Point): BoardItem {
        val points = shape.points()
        return made(ids.sorted().fold(shape) { now, id -> now.with(id.index, points[id.index].first + way) })
    }
}

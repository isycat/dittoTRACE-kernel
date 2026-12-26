package dittotrace.board.editing

import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.BoardTableCell
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Dimension
import dittotrace.board.FootprintField
import dittotrace.board.LayerItem
import dittotrace.board.Via
import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Point
import dittotrace.model.Layer
import kotlin.reflect.KClass
import kotlin.reflect.cast

/**
 * How a property with values of the type [V] is read and changed on items of the class [T]. It counts only for items that are [isOpen]
 * to it, and a changed item has to be [isRight].
 */
internal class Access<T : Any, V>(
    private val type: KClass<T>,
    private val read: T.() -> V,
    private val with: T.(V) -> T,
    private val withAny: T.(Any?) -> T?,
    private val isOpen: T.() -> Boolean,
    private val isRight: T.() -> Boolean,
) {
    fun isOpen(item: Any): Boolean = type.cast(item).isOpen()

    fun isRight(item: Any): Boolean = type.cast(item).isRight()

    fun valueOf(item: Any): V = type.cast(item).read()

    fun changed(item: Any, value: V): Any = type.cast(item).with(value)

    /** The [item] with [value], null where that is of another type than the values of this property. */
    fun changedToAny(item: Any, value: Any?): Any? = type.cast(item).withAny(value)
}

/** The accesses to one property on the kinds of items that have it. */
internal class Accesses<V>(val byOwner: Map<PropertyOwner, Access<*, V>>) {
    fun only(vararg owners: PropertyOwner): Accesses<V> = Accesses(byOwner.filterKeys { it in owners })
}

internal fun <V> on(vararg accesses: Pair<PropertyOwner, Access<*, V>>): Accesses<V> = Accesses(accesses.toMap())

internal inline fun <reified T : Any, reified V> access(
    noinline read: T.() -> V,
    noinline with: T.(V) -> T,
    noinline isOpen: T.() -> Boolean = { true },
    noinline isRight: T.() -> Boolean = { true },
): Access<T, V> = Access(T::class, read, with, { if (it is V) with(it) else null }, isOpen, isRight)

internal fun layerOf(vararg owners: PropertyOwner): Accesses<Layer> {
    val access = access<Any, _>(
        { if (this is FootprintField) text.layer else (this as LayerItem).layer },
        { if (this is FootprintField) copy(text = text.copy(layer = it)) else (this as BoardItem).withLayer(it) },
    )
    return Accesses(owners.associateWith { access })
}

internal inline fun <reified V> stroke(noinline read: Stroke.() -> V, noinline with: Stroke.(V) -> Stroke) =
    access<BoardShape, V>({ graphic.stroke.read() }, { copy(graphic = graphic.copy(stroke = graphic.stroke.with(it))) })

internal val BoardShape.canBeFilled: Boolean get() = when (val figure = figure) {
    is Figure.Segment, is Figure.Arc -> false
    is Figure.Ellipse -> figure.startAngle == null
    else -> true
}

/** What a shape on a board can be filled with: all plain fills are one there. */
internal val BoardShape.fillKind: Fill.Kind get() = when (val kind = graphic.fill.kind) {
    Fill.Kind.NONE, Fill.Kind.HATCH, Fill.Kind.REVERSE_HATCH, Fill.Kind.CROSS_HATCH -> kind
    else -> Fill.Kind.OUTLINE
}

internal fun withVisibility(bearer: Any, isVisible: Boolean?): Any = (bearer as FootprintField).copy(isVisible = isVisible == true)

internal fun BoardText.withFormat(change: (TextFormat) -> TextFormat): BoardText =
    copy(content = content.copy(format = change(content.format)), drawn = null)

internal fun BoardTextBox.withFormat(change: (TextFormat) -> TextFormat): BoardTextBox =
    copy(content = content.copy(format = change(content.format)), drawn = null)

internal inline fun <reified V> textFormat(noinline read: TextFormat.() -> V, noinline with: TextFormat.(V) -> TextFormat): Accesses<V> =
    on(
        PropertyOwner.TEXT to
            access<Any, V>({
                textOf(this).content.format.read()
            }, { value -> withText(this) { text -> text.withFormat { it.with(value) } } }),
        PropertyOwner.TEXT_BOX to access<BoardTextBox, V>({ content.format.read() }, { value -> withFormat { it.with(value) } }),
        PropertyOwner.CELL to
            access<BoardTableCell, V>({ box.content.format.read() }, { value -> copy(box = box.withFormat { it.with(value) }) }),
        PropertyOwner.DIMENSION to
            access<Dimension, V>({ text.content.format.read() }, { value -> copy(text = text.withFormat { it.with(value) }) }),
    )

internal val Dimension.arrowsPointOut: Boolean get() = (kind as? Dimension.Straight)?.arrowsPointOut ?: true

internal fun Via.withWidth(width: Int): Via =
    copy(stack = stack.copy(shapes = stack.shapes + (Layer.FRONT_COPPER to stack.main.copy(size = Point(width, width)))))

/** Whether the via has a ring around a hole from one layer to another. */
internal val Via.isPossible: Boolean get() = drill >= LEAST_DRILL && width() > drill && first != last

/** A hole of a micrometre. */
private const val LEAST_DRILL = 1000

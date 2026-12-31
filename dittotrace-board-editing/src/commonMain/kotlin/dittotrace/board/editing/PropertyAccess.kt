package dittotrace.board.editing

import dittotrace.board.Barcode
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.BoardTable
import dittotrace.board.BoardTableCell
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Dimension
import dittotrace.board.Drill
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.FootprintOverrides
import dittotrace.board.GeneratedTable
import dittotrace.board.LayerItem
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.RuleArea
import dittotrace.board.TableBody
import dittotrace.board.Track
import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.ZoneStyle
import dittotrace.board.relayered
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
    private val isOpen: T.() -> Boolean,
    private val isRight: T.() -> Boolean,
) {
    fun isOpen(item: Any): Boolean = type.cast(item).isOpen()

    fun isRight(item: Any): Boolean = type.cast(item).isRight()

    fun valueOf(item: Any): V = type.cast(item).read()

    fun changed(item: Any, value: V): Any = type.cast(item).with(value)
}

/** The accesses to one property on the kinds of items that have it. */
internal class Accesses<V>(val byOwner: Map<PropertyOwner, Access<*, V>>) {
    fun only(vararg owners: PropertyOwner): Accesses<V> = Accesses(byOwner.filterKeys { it in owners })
}

internal fun <V> on(vararg accesses: Pair<PropertyOwner, Access<*, V>>): Accesses<V> = Accesses(accesses.toMap())

internal inline fun <reified T : Any, V> access(
    noinline read: T.() -> V,
    noinline with: T.(V) -> T,
    noinline isOpen: T.() -> Boolean = { true },
    noinline isRight: T.() -> Boolean = { true },
): Access<T, V> = Access(T::class, read, with, isOpen, isRight)

internal fun layerOf(vararg owners: PropertyOwner): Accesses<Layer> {
    val access = access<Any, _>(
        { if (this is FootprintField) text.layer else (this as LayerItem).layer },
        { if (this is FootprintField) copy(text = text.copy(layer = it)) else (this as BoardItem).withLayer(it) },
    )
    return Accesses(owners.associateWith { access })
}

internal fun BoardItem.withLayer(new: Layer): BoardItem {
    val moved = checkNotNull(relayered { new })
    return if (moved is BoardShape && !new.isCopper) moved.copy(net = Nets.NONE) else moved
}

internal fun <V> stroke(read: Stroke.() -> V, with: Stroke.(V) -> Stroke) =
    access<BoardShape, V>({ graphic.stroke.read() }, { copy(graphic = graphic.copy(stroke = graphic.stroke.with(it))) })

internal fun Track.withWidth(width: Int): Track = when (this) {
    is TrackSegment -> copy(width = width)
    is TrackArc -> copy(width = width)
}

internal fun Track.withMask(hasOpening: Boolean, margin: Int?): Track = when (this) {
    is TrackSegment -> copy(hasMaskOpening = hasOpening, maskMargin = margin)
    is TrackArc -> copy(hasMaskOpening = hasOpening, maskMargin = margin)
}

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

internal fun BoardShape.withFill(kind: Fill.Kind): BoardShape = copy(graphic = graphic.copy(fill = graphic.fill.copy(kind = kind)))

/** The text of [bearer], which is one or is a field. */
internal fun textOf(bearer: Any): BoardText = (bearer as? FootprintField)?.text ?: bearer as BoardText

internal fun withText(bearer: Any, change: (BoardText) -> BoardText): Any = when (bearer) {
    is FootprintField -> bearer.copy(text = change(bearer.text))
    else -> change(bearer as BoardText)
}

internal fun withVisibility(bearer: Any, isVisible: Boolean?): Any = (bearer as FootprintField).copy(isVisible = isVisible == true)

internal fun <V> textFormat(read: TextFormat.() -> V, with: TextFormat.(V) -> TextFormat): Accesses<V> {
    fun StyledText.changed(value: V) = copy(format = format.with(value))
    fun BoardText.changed(value: V) = copy(content = content.changed(value), drawn = null)
    fun BoardTextBox.changed(value: V) = copy(content = content.changed(value), drawn = null)
    return on(
        PropertyOwner.TEXT to access<Any, V>({ textOf(this).content.format.read() }, { value -> withText(this) { it.changed(value) } }),
        PropertyOwner.TEXT_BOX to access<BoardTextBox, V>({ content.format.read() }, { changed(it) }),
        PropertyOwner.CELL to access<BoardTableCell, V>({ box.content.format.read() }, { copy(box = box.changed(it)) }),
        PropertyOwner.DIMENSION to access<Dimension, V>({ text.content.format.read() }, { copy(text = text.changed(it)) }),
    )
}

internal fun <V> tableBody(read: TableBody.() -> V, with: TableBody.(V) -> TableBody) = access<BoardItem, V>(
    { if (this is GeneratedTable) body.read() else (this as BoardTable).body.read() },
    { if (this is GeneratedTable) copy(body = body.with(it)) else (this as BoardTable).copy(body = body.with(it)) },
)

internal fun <V> tables(read: TableBody.() -> V, with: TableBody.(V) -> TableBody): Accesses<V> =
    on(PropertyOwner.TABLE to tableBody(read, with), PropertyOwner.GENERATED_TABLE to tableBody(read, with))

internal fun <V> dimensionValue(read: Dimension.ValueStyle.() -> V, with: Dimension.ValueStyle.(V) -> Dimension.ValueStyle): Accesses<V> =
    on(
        PropertyOwner.DIMENSION to
            access<Dimension, V>({ value.read() }, { copy(value = value.with(it)) }, { kind !is Dimension.Leader }),
    )

internal fun <V> dimensionLines(
    read: Dimension.LineStyle.() -> V,
    with: Dimension.LineStyle.(V) -> Dimension.LineStyle,
    isOpen: (Dimension.Kind) -> Boolean,
): Accesses<V> = on(PropertyOwner.DIMENSION to access<Dimension, V>({ lines.read() }, { copy(lines = lines.with(it)) }, { isOpen(kind) }))

internal val Dimension.arrowsPointOut: Boolean get() = (kind as? Dimension.Straight)?.arrowsPointOut ?: true

internal fun Dimension.withArrows(pointOut: Boolean): Dimension = when (val kind = kind) {
    is Dimension.Aligned -> copy(kind = kind.copy(arrowsPointOut = pointOut))
    is Dimension.Orthogonal -> copy(kind = kind.copy(arrowsPointOut = pointOut))
    else -> this
}

internal fun Via.withWidth(width: Int): Via =
    copy(stack = stack.copy(shapes = stack.shapes + (Layer.FRONT_COPPER to stack.main.copy(size = Point(width, width)))))

internal fun Via.withDrill(size: Int): Via =
    copy(stack = stack.copy(drill = (stack.drill ?: Drill(Point.ZERO)).copy(size = Point(size, size))))

/** Whether the via has a ring around a hole from one layer to another. */
internal val Via.isPossible: Boolean get() = drill >= LEAST_DRILL && width() > drill && first != last

/** A hole of a micrometre. */
private const val LEAST_DRILL = 1000

internal fun <V> viaFinish(read: PadStack.() -> V, with: PadStack.(V) -> PadStack): Accesses<V> =
    on(PropertyOwner.VIA to access<Via, V>({ stack.read() }, { copy(stack = stack.with(it)) }))

/** One for what all layers of a pad have in common. */
internal fun <V> padShape(read: PadShape.() -> V, with: PadShape.(V) -> PadShape): Accesses<V> =
    on(PropertyOwner.PAD to access<Pad, V>({ stack.main.read() }, { value -> copy(stack = stack.withShapes { it.with(value) }) }))

internal fun <V> footprintOverride(read: FootprintOverrides.() -> V, with: FootprintOverrides.(V) -> FootprintOverrides): Accesses<V> =
    on(PropertyOwner.FOOTPRINT to access<Footprint, V>({ overrides.read() }, { copy(overrides = overrides.with(it)) }))

internal fun <V> zoneStyle(
    read: ZoneStyle.() -> V,
    with: ZoneStyle.(V) -> ZoneStyle,
    isRight: ZoneStyle.() -> Boolean = { true },
    isOpen: ZoneStyle.() -> Boolean,
): Accesses<V> = on(
    PropertyOwner.ZONE to access<Zone, V>(
        { style.read() },
        { withStyle(style.with(it)).copy(isFilled = false) },
        { isOnCopper && style.isOpen() },
        { style.isRight() },
    ),
)

internal fun <V> hatch(
    read: ZoneStyle.Hatch.() -> V,
    with: ZoneStyle.Hatch.(V) -> ZoneStyle.Hatch,
    isRight: ZoneStyle.() -> Boolean = { true },
): Accesses<V> = zoneStyle({ hatch.read() }, { copy(hatch = hatch.with(it)) }, isRight) { mode == ZoneStyle.Mode.HATCH }

internal fun <V> thieving(
    read: ZoneStyle.Thieving.() -> V,
    with: ZoneStyle.Thieving.(V) -> ZoneStyle.Thieving,
    isFor: (ZoneStyle.Thieving.Pattern) -> Boolean = { true },
): Accesses<V> = zoneStyle({ thieving.read() }, { copy(thieving = thieving.with(it)) }) {
    mode == ZoneStyle.Mode.THIEVING && isFor(thieving.pattern)
}

internal fun <V> ruleArea(read: RuleArea.() -> V, with: RuleArea.(V) -> RuleArea): Accesses<V> =
    on(PropertyOwner.RULE_AREA to access<Zone, V>({ checkNotNull(rule).read() }, { copy(rule = checkNotNull(rule).with(it)) }))

/** This with another width or height. Codes that are square stay so. */
internal fun Barcode.withSize(width: Int = size.x, height: Int = size.y): Barcode = when {
    kind != Barcode.Kind.QR && kind != Barcode.Kind.MICRO_QR && kind != Barcode.Kind.DATA_MATRIX -> copy(size = Point(width, height))
    width != size.x -> copy(size = Point(width, width))
    else -> copy(size = Point(height, height))
}

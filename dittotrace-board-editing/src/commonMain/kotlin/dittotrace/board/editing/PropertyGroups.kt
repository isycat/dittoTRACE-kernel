package dittotrace.board.editing

import dittotrace.board.BoardItem
import dittotrace.board.BoardTable
import dittotrace.board.Dimension
import dittotrace.board.Footprint
import dittotrace.board.FootprintOverrides
import dittotrace.board.GeneratedTable
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.TableBody
import dittotrace.board.Via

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

internal fun <V> viaFinish(read: PadStack.() -> V, with: PadStack.(V) -> PadStack): Accesses<V> =
    on(PropertyOwner.VIA to access<Via, V>({ stack.read() }, { copy(stack = stack.with(it)) }))

/** One for what all layers of a pad have in common. */
internal fun <V> padShape(read: PadShape.() -> V, with: PadShape.(V) -> PadShape): Accesses<V> =
    on(PropertyOwner.PAD to access<Pad, V>({ stack.main.read() }, { value -> copy(stack = stack.withShapes { it.with(value) }) }))

internal fun <V> footprintOverride(read: FootprintOverrides.() -> V, with: FootprintOverrides.(V) -> FootprintOverrides): Accesses<V> =
    on(PropertyOwner.FOOTPRINT to access<Footprint, V>({ overrides.read() }, { copy(overrides = overrides.with(it)) }))

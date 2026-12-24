package dittotrace.board.rules

import dittotrace.board.NetItem
import dittotrace.board.Pad
import dittotrace.board.TeardropStyle
import dittotrace.board.Track
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.ZoneJoin
import dittotrace.board.ZoneStyle
import dittotrace.board.rules.RuleValue.Companion.of
import dittotrace.board.view.PlacedItem
import dittotrace.drawing.LineStyle
import dittotrace.model.Layer

/** Takes the properties of all kinds of items, with the names that KiCad gives them. */
internal class PropertyList(private val take: (ItemKind, String, Boolean, PropertyReader) -> Unit) {
    fun add(kind: ItemKind, name: String, isPlace: Boolean = false, reader: PropertyReader) = take(kind, name, isPlace, reader)
}

/** Takes the properties of items of the class [T], which [cast] finds in the placed items. */
internal class PropertySection<T>(private val list: PropertyList, private val kinds: List<ItemKind>, private val cast: (PlacedItem) -> T) {
    fun say(name: String, isPlace: Boolean = false, value: (T) -> RuleValue) =
        kinds.forEach { kind -> list.add(kind, name, isPlace) { item, _ -> value(cast(item)) } }

    fun ask(name: String, value: (T, BoardFacts) -> RuleValue) =
        kinds.forEach { kind -> list.add(kind, name) { item, facts -> value(cast(item), facts) } }

    /** A coordinate, which is where the item is and not what it is. */
    fun place(name: String, value: (T) -> RuleValue) = say(name, isPlace = true, value)
}

internal fun <T> PropertyList.section(vararg kinds: ItemKind, cast: (PlacedItem) -> T, fill: PropertySection<T>.() -> Unit) =
    PropertySection(this, kinds.toList(), cast).fill()

internal inline fun given(condition: Boolean, value: () -> RuleValue): RuleValue = if (condition) value() else RuleValue.Missing

internal fun lineStyle(style: LineStyle): RuleValue = of(
    when (style) {
        LineStyle.DEFAULT, LineStyle.SOLID -> "Solid"
        LineStyle.DASH -> "Dashed"
        LineStyle.DOT -> "Dotted"
        LineStyle.DASH_DOT -> "Dash-Dot"
        LineStyle.DASH_DOT_DOT -> "Dash-Dot-Dot"
    },
)

internal fun join(join: ZoneJoin?): RuleValue = of(
    when (join) {
        null -> "Inherited"
        ZoneJoin.NONE -> "None"
        ZoneJoin.SPOKES -> "Thermal reliefs"
        ZoneJoin.SOLID -> "Solid"
        ZoneJoin.SPOKES_FOR_HOLES -> "Thermal reliefs for PTH"
    },
)

internal fun PropertyList.addCommon() {
    val everyKind = ItemKind.entries.toTypedArray()
    everyKind.forEach { kind ->
        add(kind, "Type") { item, _ -> of(item.typeName) }
        add(kind, "Parent") { item, _ -> of(item.footprint?.reference.orEmpty()) }
        add(kind, "Locked") { item, _ -> of(item.item.isLocked) }
    }
    val hasLayer = everyKind.filter { it != ItemKind.PAD && it != ItemKind.VIA && it != ItemKind.GRID && it != ItemKind.GROUP }
    hasLayer.forEach { kind ->
        add(kind, "Layer") { item, facts ->
            val zone = item.item as? Zone
            given(zone == null || zone.isThieving) { item.layers.firstOrNull()?.let(facts::layer) ?: RuleValue.Missing }
        }
    }
    val connected = listOf(ItemKind.PAD, ItemKind.TRACK, ItemKind.VIA, ItemKind.ZONE, ItemKind.SHAPE, ItemKind.TEXT_BOX)
    connected.forEach { kind ->
        add(kind, "Net") { item, facts -> given(item.showsNet) { of(facts.netName(item.net)) } }
        add(kind, "Net Class") { item, facts -> given(item.showsNet) { of(facts.netClass(item.net).name) } }
        add(kind, "NetClass") { item, facts -> of(facts.netClass(item.net)) }
        add(kind, "NetName") { item, facts -> of(facts.netName(item.net)) }
    }
    val teardrops = listOf<Pair<String, (TeardropStyle) -> RuleValue>>(
        "Enable Teardrops" to { of(it.isOn) },
        "Best Length Ratio" to { of(it.lengthRatio) },
        "Max Length" to { of(it.longest) },
        "Best Width Ratio" to { of(it.widthRatio) },
        "Max Width" to { of(it.widest) },
        "Curved Teardrops" to { of(it.isCurved) },
        "Prefer Zone Connections" to { of(!it.isOnPadsInZones) },
        "Allow Teardrops To Span Two Tracks" to { of(it.spansTwoTracks) },
        "Max Width Ratio" to { of(it.filterRatio) },
    )
    connected.forEach { kind ->
        teardrops.forEach { (name, value) ->
            add(kind, name) { item, _ -> item.teardrops?.let(value) ?: RuleValue.Missing }
        }
    }
}

private val PlacedItem.teardrops: TeardropStyle? get() = when (val item = item) {
    is Pad -> item.teardrops
    is Via -> item.teardrops
    else -> null
}

internal val Zone.isThieving: Boolean get() = rule == null && style.mode == ZoneStyle.Mode.THIEVING

internal val Zone.isCopperFill: Boolean get() = rule == null && layers.firstOrNull()?.isCopper == true

/** Whether the net is one of its properties, which it is not for what can only be on no net. */
private val PlacedItem.showsNet: Boolean get() = when (val item = item) {
    is Pad -> item.kind != Pad.Kind.HOLE
    is Zone -> item.isCopperFill && !item.isThieving
    is NetItem -> item is Track || item is Via || layers.copper.isNotEmpty()
    else -> false
}

package dittotrace.board.editing

import dittotrace.board.BoardText
import dittotrace.board.Footprint
import dittotrace.board.NetItem
import dittotrace.board.Nets
import dittotrace.board.Track
import dittotrace.board.Via
import dittotrace.board.view.BoardView
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PlacedItem

/** What things on a board can have in common. */
enum class Trait {
    /** What kind of thing it is. */
    KIND,
    LAYERS,
    NET,

    /** The nets with the same net classes. */
    NET_CLASS,

    /** The nets whose names differ only in a number or in the sign of a pair at their end, as `D0` to `D7`. */
    NET_GROUP,

    /** The width of a track, or the size of a via. */
    SIZE,
    VALUE,

    /** The library footprint that it was placed from. */
    LIBRARY_FOOTPRINT,

    /** The sheet of the schematic that its symbol is on. */
    SHEET,
    TEXT,
}

/** Finds what is like something that is chosen. [classOf] says of which net class a net is, by its name. */
class Alike(private val view: BoardView, private val classOf: (String) -> String? = { null }) {
    private val nets = view.board.nets

    /** What [item] is by each trait that it has. */
    fun traitsOf(item: PlacedItem): Map<Trait, Any> = buildMap {
        put(Trait.KIND, PropertyOwner.of(item.item) ?: item.item::class)
        put(Trait.LAYERS, item.layers)
        when (val it = item.item) {
            is Track -> put(Trait.SIZE, it.width)
            is Via -> put(Trait.SIZE, it.stack.shapes to it.stack.drill?.size)
            is BoardText -> put(Trait.TEXT, it.content.text)
            is Footprint -> {
                put(Trait.VALUE, it.value)
                put(Trait.LIBRARY_FOOTPRINT, it.source)
                if (it.origin.sheetFile.isNotEmpty() || it.origin.sheetName.isNotEmpty()) put(Trait.SHEET, it.origin.sheetName)
            }
            else -> Unit
        }
        if (item.item is NetItem && item.net != Nets.NONE) {
            val name = nets.name(item.net)
            put(Trait.NET, item.net)
            put(Trait.NET_GROUP, groupOfNet(name))
            classOf(name)?.let { put(Trait.NET_CLASS, it) }
        }
    }

    /**
     * Everything that is like [chosen] in all of [traits] and in all of [properties] that it has, and that itself. Parts of footprints are
     * found where the chosen thing is one, and footprints as wholes where it is one.
     */
    fun find(chosen: PlacedItem, traits: Set<Trait>, properties: Set<ItemProperty> = emptySet()): List<PlacedItem> {
        val wanted = traitsOf(chosen).filterKeys { it in traits }
        val values = valuesOf(chosen, properties)
        if (wanted.isEmpty() && values.isEmpty()) return listOf(chosen)
        val found = ArrayList<PlacedItem>()
        view.forEach { item ->
            val isOfLevel = (item.parent == null) == (chosen.parent == null) || wanted.keys.any { it in OF_NETS }
            if (!isOfLevel || (item is FootprintItem) != (chosen is FootprintItem)) return@forEach
            val has = traitsOf(item)
            if (wanted.all { has[it.key] == it.value } &&
                valuesOf(item, properties).let { own -> values.all { own[it.key] == it.value } }
            ) {
                found += item
            }
        }
        return found
    }

    private fun valuesOf(item: PlacedItem, properties: Set<ItemProperty>): Map<ItemProperty, Any?> {
        val owner = PropertyOwner.of(item.item) ?: return emptyMap()
        return properties.filter { owner in it.owners }.associateWith { it.accesses.byOwner.getValue(owner).valueOf(item.item) }
    }

    companion object {
        private val OF_NETS = setOf(Trait.NET, Trait.NET_CLASS, Trait.NET_GROUP)
        private val PAIR_ENDS = listOf("_P", "_N", "+", "-")
        private val NUMBER = Regex("\\[?\\d+]?$")

        /** What the name of a net has in common with those that differ in a number or a sign at the end. */
        fun groupOfNet(name: String): String {
            val base = PAIR_ENDS.firstOrNull(name::endsWith)?.let(name::removeSuffix) ?: name
            return base.replace(NUMBER, "").ifEmpty { base }
        }
    }
}

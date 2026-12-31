package dittotrace.schematic

import dittotrace.drawing.Paper
import dittotrace.drawing.TitleBlock
import dittotrace.geometry.BoxTree
import dittotrace.model.Table
import dittotrace.model.Uuid

/** A name for signals that run together in a bus. */
data class BusAlias(val name: String, val members: List<String>)

/** What one file of a schematic holds. A file can be shown by many sheets. */
data class SheetFile(
    val id: Uuid,
    val paper: Paper = Paper(Paper.Size.A4),
    val titleBlock: TitleBlock = TitleBlock.NONE,

    /** The sheet's own copies of the library symbols it uses, by [Symbol.libraryName]. */
    val symbols: Map<String, LibrarySymbol> = emptyMap(),
    val items: Table<SchematicItem> = Table(),
    val busAliases: List<BusAlias> = emptyList(),
    private val lastPlaces: LastPlaces = LastPlaces(),
) {
    /** Where its items are. An edit works out only the places of what it changes. */
    val places: SheetPlaces get() = lastPlaces.of(this)

    /** This with other [items], which stand at [connections] with [groups] among them. */
    fun withItems(items: Table<SchematicItem>, connections: BoxTree, groups: Set<Int>): SheetFile =
        copy(items = items).also { lastPlaces.keep(SheetPlaces(it, connections, groups)) }

    fun librarySymbol(symbol: Symbol): LibrarySymbol? = symbols[symbol.libraryName]
}

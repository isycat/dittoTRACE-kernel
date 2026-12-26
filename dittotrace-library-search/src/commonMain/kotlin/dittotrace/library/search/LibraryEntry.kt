package dittotrace.library.search

import dittotrace.board.Footprint
import dittotrace.board.pinCount
import dittotrace.model.LibraryId
import dittotrace.schematic.FieldKind
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.whole

/** Something in a library as the search knows it. It is small, so that all of the libraries can be kept. */
data class LibraryEntry(
    val kind: Kind,
    val id: LibraryId,
    val description: String = "",
    val keywords: String = "",
    /** How many pins a symbol has, or a footprint has pads for. */
    val pins: Int = 0,
    /** The footprint that a symbol comes with. */
    val footprint: LibraryId? = null,
    /** The patterns of names of footprints that suit a symbol. */
    val filters: List<String> = emptyList(),
    /** Other fields by name, as the number to order the part by. */
    val fields: Map<String, String> = emptyMap(),
) {
    enum class Kind { SYMBOL, FOOTPRINT, BLOCK }

    companion object {
        /** The entries for the [symbols] of a library called [library], by their names in it. */
        fun ofSymbols(library: String, symbols: Map<String, LibrarySymbol>): List<LibraryEntry> = symbols.map { (name, symbol) ->
            val whole = symbol.whole(symbols::get) ?: symbol
            val footprint = whole.field(FieldKind.FOOTPRINT)?.text.orEmpty()
            LibraryEntry(
                Kind.SYMBOL,
                LibraryId(library, name),
                whole.field(FieldKind.DESCRIPTION)?.text.orEmpty(),
                whole.keywords,
                whole.pins.filter { it.bodyStyle <= 1 }.mapTo(HashSet()) { it.number }.size,
                footprint.takeIf { it.isNotEmpty() }?.let { LibraryId(it.substringBefore(':', ""), it.substringAfter(':')) },
                whole.footprintFilters.filter { it.isNotEmpty() },
                whole.fields.filter { it.kind == FieldKind.USER && it.text.isNotEmpty() }.associate { it.name to it.text },
            )
        }

        fun of(library: String, footprint: Footprint): LibraryEntry = LibraryEntry(
            Kind.FOOTPRINT,
            LibraryId(library, footprint.source.name),
            footprint.description,
            footprint.keywords,
            footprint.pinCount,
        )
    }
}

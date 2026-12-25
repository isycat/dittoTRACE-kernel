package dittotrace.schematic.editing

import dittotrace.model.Command
import dittotrace.model.LibraryId
import dittotrace.model.Outcome
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.whole

/** The symbols of a library that is edited, by name. */
data class SymbolSet(val symbols: Map<String, LibrarySymbol> = emptyMap()) {
    /** The names of the symbols made from those called [names], from the ones made from these, and so on. */
    fun madeFrom(names: Set<String>): Set<String> {
        val children = symbols.values.groupBy({ it.parent }, { it.name })
        val found = LinkedHashSet<String>()
        val left = ArrayDeque(names)
        while (left.isNotEmpty()) {
            for (child in children[left.removeFirst()].orEmpty()) {
                if (child !in names &&
                    found.add(child)
                ) {
                    left += child
                }
            }
        }
        return found
    }

    fun whole(name: String): LibrarySymbol? = symbols[name]?.whole(symbols::get)

    /** Why the library would not be right, or null. */
    internal fun refusal(): Outcome.Refused? {
        val nameless = symbols.keys.find { it.isEmpty() || LibraryId.firstForbidden(it) >= 0 }
        val lone = symbols.values.find { it.parent != null && it.parent !in symbols }
        return when {
            nameless != null -> Outcome.Refused("A symbol cannot be called '$nameless'")
            lone != null -> Outcome.Refused("${lone.name} is made from ${lone.parent}, which is not in the library")
            else -> symbols.keys.find { whole(it) == null }?.let { Outcome.Refused("$it is made from itself") }
        }
    }

    internal fun checked(): Outcome<SymbolSet> = refusal() ?: Outcome.Done(this)
}

/**
 * Puts [symbol] into the library, in place of the one called [replacing]. Symbols made from that one are made from the new one
 * then. A symbol of the same name that is not to be replaced is in the way.
 */
data class PutSymbol(val symbol: LibrarySymbol, val replacing: String? = null) : Command<SymbolSet> {
    override val name get() = if (replacing == null) "Add Symbol" else "Change Symbol"

    override fun applyTo(design: SymbolSet): Outcome<SymbolSet> {
        val new = symbol.name
        return when {
            replacing != null && replacing !in design.symbols -> Outcome.Refused("There is no symbol $replacing")
            new != replacing && new in design.symbols -> Outcome.Refused("There is a symbol $new")
            replacing == null -> SymbolSet(design.symbols + (new to symbol)).checked()
            else -> SymbolSet(design.symbols.values.map { replaced(it, replacing) }.associateBy { it.name }).checked()
        }
    }

    private fun replaced(own: LibrarySymbol, old: String): LibrarySymbol = when {
        own.name == old -> symbol
        own.parent == old && old != symbol.name -> own.copy(parent = symbol.name)
        else -> own
    }
}

/** Gives symbols other names, which some of them may have now. */
data class RenameSymbols(val names: Map<String, String>) : Command<SymbolSet> {
    override val name get() = "Rename Symbol"

    override fun applyTo(design: SymbolSet): Outcome<SymbolSet> {
        names.keys.find { it !in design.symbols }?.let { return Outcome.Refused("There is no symbol $it") }
        val renamed = design.symbols.values.map { symbol ->
            symbol.copy(
                id = symbol.id.copy(name = names[symbol.name] ?: symbol.name),
                parent = symbol.parent?.let { names[it] ?: it },
            )
        }
        val taken = renamed.groupBy { it.name }.values.find { it.size > 1 }
        if (taken != null) return Outcome.Refused("There would be more than one symbol ${taken.first().name}")
        return SymbolSet(renamed.associateBy { it.name }).checked()
    }
}

/** Takes symbols out of the library, with those made from them. */
data class RemoveSymbols(val names: Set<String>) : Command<SymbolSet> {
    override val name get() = "Delete Symbol"

    override fun applyTo(design: SymbolSet): Outcome<SymbolSet> {
        names.find { it !in design.symbols }?.let { return Outcome.Refused("There is no symbol $it") }
        return Outcome.Done(SymbolSet(design.symbols - names - design.madeFrom(names)))
    }
}

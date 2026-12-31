package dittotrace.schematic.editing

import dittotrace.schematic.Hierarchy

/**
 * Symbols whose copies, on all sheets that show their file, have one reference and are told apart by the suffixes of the sheets.
 * Symbols whose copies are different units of their part are apart from that: each has a reference of its own.
 */
internal class SharedReferences(private val hierarchy: Hierarchy, all: List<NumberedSymbol>) {
    private val byKey = all.groupBy { it.key }

    /** The copies that have the reference of [symbol]. */
    fun copies(symbol: NumberedSymbol): List<NumberedSymbol> = if (symbol.isShared) byKey.getValue(symbol.key) else listOf(symbol)

    /** One of [symbols] for all that share a reference: the one on the first sheet that shows the file. */
    fun representatives(symbols: List<NumberedSymbol>): List<NumberedSymbol> {
        val firsts = HashMap<String, Any?>()
        return symbols.distinctBy { it.sharedKey }.map { symbol ->
            val first = firsts.getOrPut(symbol.key.file) { hierarchy.showing(symbol.key.file).first().path }
            if (symbol.isShared) copies(symbol).find { it.placed.place.path == first } ?: symbol else symbol
        }
    }

    /** The groups that [groups] of any copies make of the [representatives]: those with a copy in common become one. */
    fun groups(representatives: List<NumberedSymbol>, groups: List<List<NumberedSymbol>>): List<List<NumberedSymbol>> {
        val byShared = representatives.associateBy { it.sharedKey }
        val parent = HashMap<NumberedSymbol, NumberedSymbol>()

        fun root(symbol: NumberedSymbol): NumberedSymbol {
            var at = symbol
            while (true) at = parent[at]?.takeIf { it !== at } ?: return at
        }
        for (group in groups) {
            val members = group.mapNotNull { byShared[it.sharedKey] }
            for (member in members) {
                parent.getOrPut(member) { member }
                parent[root(member)] = root(members.first())
            }
        }
        return representatives.filter(parent::containsKey).groupBy(::root).values.toList()
    }

    /**
     * Marks those of [symbols] as new whose reference something else has: one of [others], or an earlier one of them, by itself or
     * with a suffix. A group whose members have different references is new as a whole.
     */
    fun markClashes(symbols: List<NumberedSymbol>, others: List<NumberedSymbol>, groups: List<List<NumberedSymbol>>) {
        val own = Together(groups)
        val newGroups = groups.filterTo(HashSet()) { group -> group.any { it.base != group.first().base } }
        val otherBases = CalledSymbols()
        val otherNames = CalledSymbols()
        val bases = CalledSymbols()
        val names = CalledSymbols()
        for (it in others) {
            otherBases.add(it.base, it)
            otherNames.add(it.base + it.suffix, it)
        }
        for (symbol in symbols) {
            val called = copies(symbol).map { symbol.base + it.suffix }.distinct()
            val isFree = own.canHave(symbol, otherBases[symbol.base], bases[symbol.base]) &&
                called.all { name -> own.canHave(symbol, otherNames[name], names[name]) }
            val group = own.groupOf(symbol)
            when {
                isFree -> {
                    bases.add(symbol.base, symbol)
                    called.forEach { names.add(it, symbol) }
                }
                group != null -> newGroups += group
                else -> symbol.isNew = true
            }
        }
        newGroups.forEach { group -> group.forEach { it.isNew = true } }
    }

    /** Tells which symbols can have one reference as they are units of one part. */
    private class Together(groups: List<List<NumberedSymbol>>) {
        private val groupOf = groups.flatMap { group -> group.map { it to group } }.toMap()

        fun groupOf(symbol: NumberedSymbol): List<NumberedSymbol>? = groupOf[symbol]

        /** Whether [symbol] can have what [others], which keep theirs, and those of its own that were looked at before are called. */
        fun canHave(symbol: NumberedSymbol, others: List<NumberedSymbol>, before: List<NumberedSymbol>): Boolean =
            others.all { canJoin(symbol, it) } && before.all { areTogether(symbol, it) }

        private fun canJoin(symbol: NumberedSymbol, other: NumberedSymbol) =
            symbol.part == other.part && (groupOf[symbol] ?: listOf(symbol)).none { it.unit == other.unit }

        private fun areTogether(symbol: NumberedSymbol, other: NumberedSymbol): Boolean {
            val group = groupOf[symbol]
            val otherGroup = groupOf[other]
            if (group != null && otherGroup != null) return group === otherGroup
            return symbol.unit != other.unit && symbol.part == other.part
        }
    }
}

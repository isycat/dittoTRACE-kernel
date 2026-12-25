package dittotrace.schematic.editing

import dittotrace.model.compareNatural
import dittotrace.schematic.Numbering

/**
 * Gives numbers to symbols, next to [others] that keep theirs. Where [showing] tells the places of a file, the copies of a
 * symbol there share its number, and what they are called with their suffixes must be free too.
 */
internal class Numberer(
    private val numbering: Numbering,
    private val others: List<NumberedSymbol>,
    private val showing: ((NumberedSymbol) -> List<NumberedSymbol>)? = null,
) {
    private data class UnitName(val reference: String, val unit: Int)

    private val inUse = NumbersInUse(if (numbering.reuses) null else numbering.used)
    private val units = HashSet<UnitName>()
    private val called = CalledSymbols()

    init {
        for (other in others) {
            hold(other)
            if (!other.isNew) units += UnitName(other.reference, other.unit)
        }
    }

    private fun hold(symbol: NumberedSymbol) {
        if (symbol.isNew) return
        inUse.add(symbol.prefix, symbol.number ?: return, symbol.part, symbol.unit)
        if (showing != null) for (it in copies(symbol)) called.add(symbol.reference + it.suffix, symbol)
    }

    private fun copies(symbol: NumberedSymbol) =
        if (symbol.turn >= 0 && symbol.isShared) showing?.invoke(symbol).orEmpty() else listOf(symbol)

    /**
     * Numbers those of [symbols] that are new. The members of a group in [groups] get one number as far as they are of one part.
     * With [startsAtOwn] the search starts at the number a symbol has, and goes on from there for the next.
     */
    fun number(symbols: List<NumberedSymbol>, groups: Map<NumberedSymbol, List<NumberedSymbol>>, startsAtOwn: Boolean = false) {
        val sorted = symbols.sortedWith(ORDERS.getValue(numbering.order))
        sorted.forEachIndexed { turn, symbol -> symbol.turn = turn }
        sorted.forEach(::hold)
        val step = numbering.start.step
        val done = HashSet<NumberedSymbol>()
        var first: NumberedSymbol? = null
        var lowest = 0
        for (symbol in sorted) {
            if (symbol in done) continue
            if (first == null || startsOver(first, symbol, step)) {
                first = symbol
                lowest = lowest(symbol)
            }
            if (startsAtOwn && step == 0) lowest = symbol.number?.takeIf { it > 0 } ?: lowest
            val group = if (symbol.hasUnits) groups[symbol].orEmpty() else emptyList()
            if (symbol.isNew) give(symbol, lowest, group)
            for (member in group) if (join(member, symbol)) done += member
        }
    }

    /** Whether the numbers begin anew for [symbol] after those from [first] on. */
    private fun startsOver(first: NumberedSymbol, symbol: NumberedSymbol, step: Int): Boolean =
        first.prefix != symbol.prefix || (step > 0 && first.sheetNumber != symbol.sheetNumber)

    private fun lowest(symbol: NumberedSymbol) =
        if (numbering.start.step > 0) symbol.sheetNumber * numbering.start.step + 1 else numbering.first + 1

    private fun give(symbol: NumberedSymbol, lowest: Int, group: List<NumberedSymbol>) {
        val same = group.filter { it.part == symbol.part && it !== symbol }
        val wanted = if (symbol.hasUnits) same.mapTo(hashSetOf(symbol.unit)) { it.unit } else emptySet()
        val candidates = if (showing == null) emptyList() else (same.filter { it.prefix == symbol.prefix } + symbol).flatMap(::copies)
        val number = inUse.firstFree(symbol.prefix, lowest, symbol.part, wanted) { number ->
            val reference = symbol.prefix + symbol.digitsOf(number)
            candidates.none { called.isTaken(reference + it.suffix, it) }
        }
        symbol.give(symbol.digitsOf(number))
        hold(symbol)
    }

    /** Gives [member] the number of [first] if the unit is free. */
    private fun join(member: NumberedSymbol, first: NumberedSymbol): Boolean {
        if (member === first) units += UnitName(first.reference, first.unit)
        if (member.part != first.part || member.turn <= first.turn || member.prefix != first.prefix) return false
        if (!units.add(UnitName(first.reference, member.unit))) return false
        if (member.isNew || member.digits != first.digits) {
            member.give(first.digits)
            hold(member)
        }
        return true
    }

    /** Numbers one new [symbol] that belongs to no group. What it is called with each of [suffixes] must be free. */
    fun numberAlone(symbol: NumberedSymbol, suffixes: List<String> = emptyList()) {
        val wanted = if (symbol.hasUnits) setOf(symbol.unit) else emptySet()
        val number = inUse.firstFree(symbol.prefix, lowest(symbol), symbol.part, wanted) { number ->
            suffixes.none { called.isTaken(symbol.prefix + symbol.digitsOf(number) + it, symbol) }
        }
        symbol.give(symbol.digitsOf(number))
        hold(symbol)
    }

    private companion object {
        val BY_NAME = Comparator<NumberedSymbol> { a, b ->
            compareNatural(a.prefix, b.prefix, ignoreCase = true).let { if (it != 0) it else a.prefix.compareTo(b.prefix) }
        }.thenBy { it.sheetNumber }

        val ORDERS = mapOf(
            Numbering.Order.BY_X to BY_NAME.thenBy { it.placed.symbol.at.x }.thenBy { it.placed.symbol.at.y },
            Numbering.Order.BY_Y to BY_NAME.thenBy { it.placed.symbol.at.y }.thenBy { it.placed.symbol.at.x },
        ).mapValues { (_, order) -> order.thenBy { it.placed.symbol.id }.thenBy { it.placed.place.number } }
    }
}

/** Symbols by what they are called in full. */
internal class CalledSymbols {
    private val symbols = HashMap<String, MutableList<NumberedSymbol>>()

    fun add(name: String, symbol: NumberedSymbol) {
        symbols.getOrPut(name) { mutableListOf() } += symbol
    }

    operator fun get(name: String): List<NumberedSymbol> = symbols[name].orEmpty()

    /** Whether something other than another unit of its part has the [name] that [symbol] would get. */
    fun isTaken(name: String, symbol: NumberedSymbol): Boolean = get(name).any { it.unit == symbol.unit || it.part != symbol.part }
}

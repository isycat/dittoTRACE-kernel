package dittotrace.schematic.editing

import dittotrace.model.LibraryId
import dittotrace.schematic.UsedReferences

/** What symbols must agree in to be units of one part. */
internal data class Part(val source: LibraryId, val value: String)

/**
 * The numbers that symbols have, by prefix, and the next one that is free. A number stays in use once it is, so the search for
 * the next goes on from where it last ended. [spent] are numbers not to be given again.
 */
internal class NumbersInUse(private val spent: UsedReferences?) {
    /** Who has a number: units of [part], or symbols that no other can join where it is null. */
    private class Holders(var part: Part?) {
        val units = HashSet<Int>()
    }

    private data class Slot(val prefix: String, val number: Int)

    private data class Search(val prefix: String, val from: Int, val part: Part?, val units: Set<Int>)

    private val holders = HashMap<Slot, Holders>()
    private val reached = HashMap<Search, Int>()

    fun add(prefix: String, number: Int, part: Part, unit: Int) {
        val at = holders.getOrPut(Slot(prefix, number)) { Holders(part) }
        if (at.part != part) at.part = null
        at.units += unit
    }

    /**
     * The first number from [from] on that is free for [units] of [part], or that nothing has where there are no units, and that
     * is as the caller [accepts].
     */
    fun firstFree(prefix: String, from: Int, part: Part, units: Set<Int> = emptySet(), accepts: (Int) -> Boolean = { true }): Int {
        val search = Search(prefix, from, part.takeIf { units.isNotEmpty() }, units)
        var number = reached[search] ?: from
        while (!isFree(prefix, number, part, units)) number++
        reached[search] = number
        while (!isFree(prefix, number, part, units) || !accepts(number)) number++
        return number
    }

    private fun isFree(prefix: String, number: Int, part: Part, units: Set<Int>): Boolean {
        val at = holders[Slot(prefix, number)] ?: return spent?.contains(prefix, number) != true
        return units.isNotEmpty() && at.part == part && units.none { it in at.units }
    }
}

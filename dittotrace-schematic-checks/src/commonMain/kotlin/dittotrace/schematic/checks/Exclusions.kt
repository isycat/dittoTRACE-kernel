package dittotrace.schematic.checks

import dittotrace.geometry.Point
import dittotrace.model.Uuid

/**
 * Finds the faults that a project accepts. An exclusion that says less of where it is fits what it leaves open. KiCad's files
 * may name the items of a fault in another order, or another of the pins at one point.
 */
internal class Exclusions(all: List<Exclusion>) {
    private val byItem = HashMap<Pair<String, Uuid?>, MutableList<Exclusion>>()
    private val byPoint = HashMap<Pair<String, Point>, MutableList<Exclusion>>()

    init {
        for (exclusion in all) {
            byItem.getOrPut(exclusion.check.key to exclusion.items.firstOrNull()) { mutableListOf() } += exclusion
            byPoint.getOrPut(exclusion.check.key to exclusion.at) { mutableListOf() } += exclusion
        }
    }

    /** [violations] with those marked that are accepted. */
    fun applyTo(violations: List<Violation>): List<Violation> = if (byItem.isEmpty()) {
        violations
    } else {
        violations.map { violation -> find(violation)?.let { violation.copy(exclusion = it) } ?: violation }
    }

    private fun find(violation: Violation): Exclusion? {
        val key = violation.check.key
        val here = byPoint[key to violation.at].orEmpty().filter { isPlaced(it, violation) }
        here.find { it.items == violation.items }?.let { return it }
        if (violation.items.size > 2) {
            val known = violation.items.toSet()
            for (item in violation.items) {
                byItem[key to item]?.find {
                    isPlaced(it, violation) && known.containsAll(it.items)
                }?.let { return it }
            }
        }
        return here.takeIf { violation.check == Check.PIN_NOT_CONNECTED }?.find { it.items.size == violation.items.size }
    }

    private fun isPlaced(it: Exclusion, violation: Violation) =
        (it.sheet == null || !violation.isOfOnePlace || it.sheet == violation.sheet) &&
            (it.itemSheets.isEmpty() || it.itemSheets == violation.itemSheets)
}

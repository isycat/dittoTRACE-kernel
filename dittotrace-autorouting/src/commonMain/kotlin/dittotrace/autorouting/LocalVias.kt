package dittotrace.autorouting

import dittotrace.board.rules.ConstraintKind
import dittotrace.routing.RoutedVia
import dittotrace.routing.RoutingBench
import dittotrace.routing.RoutingConstraint
import dittotrace.routing.ViaForm

/** The places where rules allow smaller vias than elsewhere, as under a part whose pads are close to each other. */
internal class LocalVias(private val lattice: Lattice, private val isIn: BooleanArray) {
    operator fun contains(at: Int): Boolean = isIn[at]

    /** Adds to [target] what of [runs] is in these places, or if not [isInside] what is out of them. */
    fun cut(runs: Runs, isInside: Boolean, target: Runs) = runs.forEach { y, from, to ->
        var start = from
        for (x in from..to + 1) {
            val isWanted = x <= to && isIn[lattice.index(x, y)] == isInside
            if (isWanted) continue
            if (x > start) target.add(y, start, x - 1)
            start = x + 1
        }
    }

    companion object {
        private val SIZES = setOf(ConstraintKind.VIA_DIAMETER, ConstraintKind.HOLE_SIZE)

        /** The smallest via that a rule of the user allows in some area, for nets of all kinds, or null where none is smaller than [usual]. */
        fun smallest(bench: RoutingBench, usual: ViaForm): ViaForm? {
            val rules = bench.rules.book.userRules.filter { rule ->
                val condition = rule.condition
                condition != null && condition.readsPlaces && !SizeClasses.NET_WORDS.containsMatchIn(condition.text)
            }
            fun least(kind: ConstraintKind, usual: Int): Int =
                rules.flatMap { it.constraints }.filter { it.kind == kind }.mapNotNull { it.limits.least }.filter { it > 0 }.minOrNull() ?: usual
            if (rules.none { rule -> rule.constraints.any { it.kind in SIZES } }) return null
            val drill = minOf(least(ConstraintKind.HOLE_SIZE, usual.drill), usual.drill)
            val diameter = maxOf(least(ConstraintKind.VIA_DIAMETER, usual.diameters.first()), drill + 2 * bench.rules.book.settings.least.viaRing)
            return if (diameter < usual.diameters.first()) usual.copy(diameters = listOf(diameter), drill = drill) else null
        }

        /** Where on [lattice] the rules allow the vias [forms], or null where that is nowhere. */
        fun of(bench: RoutingBench, lattice: Lattice, forms: Collection<ViaForm>): LocalVias? {
            val form = forms.maxByOrNull { it.diameters.first() } ?: return null
            val isIn = BooleanArray(lattice.size)
            var isAny = false
            for (zone in bench.rules.book.facts.zones) {
                if (zone.item.rule == null) continue
                val window = lattice.window(zone.box)
                for (y in window.top..window.bottom) for (x in window.left..window.right) {
                    val at = lattice.index(x, y)
                    isIn[at] = isIn[at] || bench.allows(RoutedVia(lattice.at(at), form, 0))
                    isAny = isAny || isIn[at]
                }
            }
            return if (isAny) LocalVias(lattice, isIn) else null
        }

        private fun RoutingBench.allows(via: RoutedVia): Boolean {
            fun least(constraint: RoutingConstraint) = rules.limits(constraint, via, null, 0)?.least ?: 0
            return least(RoutingConstraint.VIA_DIAMETER) <= via.form.diameters.first() && least(RoutingConstraint.VIA_HOLE) <= via.form.drill
        }
    }
}

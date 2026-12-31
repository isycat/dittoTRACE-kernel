package dittotrace.autorouting

import dittotrace.board.rules.ConstraintKind
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.routing.LayerRange
import dittotrace.routing.RoutedSegment
import dittotrace.routing.RoutedVia
import dittotrace.routing.RoutingBench
import dittotrace.routing.RoutingConstraint
import dittotrace.routing.ViaForm

/** Areas where rules allow smaller distances or vias than elsewhere, as under a part whose pads are close to each other. */
internal class LocalRules private constructor(
    private val zones: List<ZoneItem>,
    /** A place in one of them, to ask the rules about. */
    val at: Point,
    /** How far tracks have to be apart there. */
    val clearance: Int,
) {
    /** These areas on a [lattice]. */
    inner class Map(private val lattice: Lattice) {
        private val isIn = BooleanArray(lattice.size)
        private val windows = zones.map { lattice.window(it.box) }

        init {
            val painter = Painter(lattice)
            val runs = Runs()
            for (zone in zones) for (polygon in zone.outline.polygons) painter.inside(polygon.contours, runs)
            runs.forEach { y, from, to -> isIn.fill(true, lattice.index(from, y), lattice.index(to, y) + 1) }
        }

        operator fun contains(at: Int): Boolean = isIn[at]

        /** Whether anything of this is in [window]. */
        fun isIn(window: Window): Boolean = windows.any { it.meets(window, 0) }

        /** Adds to [target] what of [runs] is in these areas, or if not [isInside] what is out of them. */
        fun cut(runs: Runs, isInside: Boolean, target: Runs) = runs.forEach { y, from, to ->
            var start = from
            for (x in from..to + 1) {
                if (x <= to && isIn[lattice.index(x, y)] == isInside) continue
                if (x > start) target.add(y, start, x - 1)
                start = x + 1
            }
        }
    }

    companion object {
        private val SIZES = setOf(ConstraintKind.VIA_DIAMETER, ConstraintKind.HOLE_SIZE)
        private const val TRIES = 16

        /** The smallest via that a rule of the user allows in some area, for all nets, or null where none is smaller than [usual]. */
        fun smallestVia(bench: RoutingBench, usual: ViaForm): ViaForm? {
            val limits = bench.rules.book.userRules.filter { rule ->
                rule.condition.let { it != null && it.readsPlaces && !SizeClasses.NET_WORDS.containsMatchIn(it.text) }
            }.flatMap { it.constraints }.filter { it.kind in SIZES }
            fun least(kind: ConstraintKind, usual: Int): Int {
                val all = limits.filter { it.kind == kind }.mapNotNull { it.limits.least }.filter { it > 0 }
                return minOf(all.minOrNull() ?: usual, usual)
            }
            val drill = least(ConstraintKind.HOLE_SIZE, usual.drill)
            val ring = bench.rules.book.settings.least.viaRing
            val diameter = maxOf(least(ConstraintKind.VIA_DIAMETER, usual.diameters.first()), drill + 2 * ring)
            return if (diameter < usual.diameters.first()) usual.copy(diameters = listOf(diameter), drill = drill) else null
        }

        /** Where the rules allow less for the nets of [classes], or null where that is nowhere. */
        fun of(bench: RoutingBench, classes: List<SizeClass>): LocalRules? {
            val nets = classes.flatMap { it.nets }.distinct().take(2)
            val form = classes.mapNotNull { it.localVia }.maxByOrNull { it.diameters.first() }
            if (nets.size < 2 || bench.rules.book.userRules.none { it.condition?.readsPlaces == true }) return null
            fun clearance(at: Point): Int {
                val (a, b) = nets.map { RoutedSegment(Segment(at, at), 1, LayerRange.of(0), it) }
                return bench.rules.clearance(a, b, isLenient = false)
            }
            val usual = clearance(Point.ZERO)
            val areas = bench.rules.book.facts.zones.filter { it.item.rule != null }.mapNotNull { zone ->
                val at = zone.placeIn()
                val isAllowed = at != null && (form == null || bench.allows(RoutedVia(at, form, nets[0])))
                if (at != null && isAllowed) LocalRules(listOf(zone), at, clearance(at)) else null
            }.filter { form != null || it.clearance < usual }
            val best = areas.minByOrNull { it.clearance } ?: return null
            return LocalRules(areas.filter { it.clearance == best.clearance }.flatMap { it.zones }, best.at, best.clearance)
        }

        private fun ZoneItem.placeIn(): Point? {
            for (y in 1 until TRIES) {
                for (x in 1 until TRIES) {
                    val at = Point(box.left + (box.width / TRIES * x).toInt(), box.top + (box.height / TRIES * y).toInt())
                    if (outline.contains(at)) return at
                }
            }
            return null
        }

        private fun RoutingBench.allows(via: RoutedVia): Boolean {
            fun least(constraint: RoutingConstraint) = rules.limits(constraint, via, null, 0)?.least ?: 0
            val isWide = least(RoutingConstraint.VIA_DIAMETER) <= via.form.diameters.first()
            return isWide && least(RoutingConstraint.VIA_HOLE) <= via.form.drill
        }
    }
}

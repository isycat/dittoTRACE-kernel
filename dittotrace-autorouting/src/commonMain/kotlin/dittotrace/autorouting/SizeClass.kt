package dittotrace.autorouting

import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.ConstraintKind
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.routing.LayerRange
import dittotrace.routing.RouteSizes
import dittotrace.routing.RoutedItem
import dittotrace.routing.RoutedSegment
import dittotrace.routing.RoutedVia
import dittotrace.routing.RoutingBench
import dittotrace.routing.RoutingConstraint
import dittotrace.routing.ViaForm

/** Nets that get tracks and vias of the same sizes and keep the same distances. */
internal class SizeClass(
    val number: Int,
    /** The width of tracks on each layer. */
    val widths: IntArray,
    val via: ViaForm,
    /** How far apart the holes of two vias have to be. */
    val holeToHole: Int,
    /** The vias where rules allow smaller ones than elsewhere, or null where these are to be the same. */
    val localVia: ViaForm? = null,
) {
    val nets = ArrayList<Int>()

    /** The class with narrower tracks for nets that do not get through with these, or null where these are the narrowest. */
    var narrow: SizeClass? = null

    val viaRadius: Double get() = via.diameters.first() / 2.0
    val drillRadius: Double get() = via.drill / 2.0
    val widest: Int get() = widths.max()
}

/** Puts [nets] in classes, each of which has a narrower one after it where the rules allow narrower tracks. */
internal class SizeClasses(private val bench: RoutingBench, private val facts: BoardFacts, nets: List<Int>) {
    val all = ArrayList<SizeClass>()
    val of = HashMap<Int, SizeClass>()
    private val rules get() = bench.rules
    private val layerCount = rules.numbers.count

    /** Whether nets with the same clearance keep the same distance from everything, as no rule of the user says otherwise. */
    private val areAlike = rules.book.userRules.none { rule ->
        rule.constraints.any { it.kind in DISTANCES } && rule.condition?.let { NET_WORDS.containsMatchIn(it.text) } == true
    }

    private data class Key(val distances: Any, val widths: List<Int>, val via: ViaForm)

    init {
        val byKey = HashMap<Key, SizeClass>()
        for (net in nets) {
            val sizes = List(layerCount) { bench.sizes(net, it) }
            val widths = sizes.map { it.trackWidth }
            val made = byKey.getOrPut(Key(if (areAlike) sizes.map { it.clearance } else facts.netClass(net), widths, sizes[0].via)) {
                add(widths, sizes[0].via, sizes[0].holeToHole).also { wide -> wide.narrow = narrower(wide, net, sizes) }
            }
            made.nets += net
            made.narrow?.nets?.add(net)
            of[net] = made
        }
    }

    /** The class with the narrowest tracks and the smallest vias that rules allow where [wide] has no room, or null if it is that. */
    private fun narrower(wide: SizeClass, net: Int, sizes: List<RouteSizes>): SizeClass? {
        val least = sizes.map { minOf(it.trackWidth, maxOf(it.leastTrackWidth, leastWidth(net, it.leastTrackWidth), NARROWEST)) }
        val via = smallestVia(net, wide.via)
        val local = LocalRules.smallestVia(bench, via)
        val isSame = least == wide.widths.toList() && via == wide.via && local == null
        return if (isSame) null else add(least, via, wide.holeToHole, local)
    }

    private fun leastWidth(net: Int, usual: Int): Int = rules.limits(
        RoutingConstraint.WIDTH,
        RoutedSegment(Segment(Point.ZERO, Point.ZERO), 0, LayerRange.of(0), net),
        null,
        0,
    )?.least ?: usual

    private fun smallestVia(net: Int, usual: ViaForm): ViaForm {
        val least = rules.book.settings.least
        val via = RoutedVia(Point.ZERO, usual, net)
        fun least(constraint: RoutingConstraint) = rules.limits(constraint, via, null, 0)?.least ?: 0
        val drill = minOf(usual.drill, maxOf(least.hole, least(RoutingConstraint.VIA_HOLE), SMALLEST_DRILL))
        val wanted = maxOf(least.viaDiameter, least(RoutingConstraint.VIA_DIAMETER), maxOf(drill + 2 * least.viaRing, SMALLEST_VIA))
        val diameter = minOf(usual.diameters.first(), wanted)
        // A smaller hole alone would gain nothing.
        return if (diameter < usual.diameters.first()) usual.copy(diameters = listOf(diameter), drill = drill) else usual
    }

    private fun add(widths: List<Int>, via: ViaForm, holeToHole: Int, localVia: ViaForm? = null): SizeClass =
        SizeClass(all.size, widths.toIntArray(), via, holeToHole, localVia).also(all::add)

    companion object {
        /** No track is made narrower than this for want of room, whatever the rules allow. */
        private const val NARROWEST = 125_000

        /** Nor are vias made smaller than this, as those cost more to make. */
        private const val SMALLEST_VIA = 450_000
        private const val SMALLEST_DRILL = 200_000

        private val DISTANCES = setOf(
            ConstraintKind.CLEARANCE,
            ConstraintKind.HOLE_CLEARANCE,
            ConstraintKind.HOLE_TO_HOLE,
            ConstraintKind.EDGE_CLEARANCE,
            ConstraintKind.PHYSICAL_CLEARANCE,
            ConstraintKind.PHYSICAL_HOLE_CLEARANCE,
        )

        /** What conditions of rules that tell nets apart have in them. */
        val NET_WORDS = Regex("net|diffpair|fromto", RegexOption.IGNORE_CASE)
    }
}

/** What a class puts on the board, as rules ask about it: a track on [layer], or a via where that is null, in the area of [local] or elsewhere. */
internal class Probe(sizes: SizeClass, val net: Int, layer: Int?, local: LocalRules? = null) {
    private val form = sizes.localVia?.takeIf { local != null } ?: sizes.via
    private val at = local?.at ?: Point.ZERO
    private val via = if (layer == null) RoutedVia(at, form, net) else null
    val copper: RoutedItem = via ?: RoutedSegment(Segment(at, at), sizes.widths[layer!!], LayerRange.of(layer), net)
    val radius: Double = if (layer == null) form.diameters.first() / 2.0 else sizes.widths[layer] / 2.0
    val hole: RoutedItem? = via?.hole
    val holeRadius: Double = form.drill / 2.0
}

/** How far the middles of what two classes put on the board have to be apart, where they do so for different nets. */
internal class Distances(
    private val bench: RoutingBench,
    private val classes: List<SizeClass>,
    private val layers: Int,
    private val local: LocalRules?,
) {
    private val kinds = (layers + 1) * if (local == null) 1 else 2
    private val reaches = DoubleArray(classes.size * kinds * classes.size * kinds) { UNKNOWN }

    /**
     * The distance from what [a] puts on layer [on] to what [b] puts on [under]; the number after the last layer stands
     * for vias. The same again after that is for what is where [local] rules hold.
     */
    fun between(a: SizeClass, on: Int, b: SizeClass, under: Int): Double = reaches[
        ((a.number * kinds + on) * classes.size + b.number) *
            kinds +
            under,
    ]

    val largest: Double get() = reaches.max()

    init {
        for (a in classes) {
            for (b in classes) {
                for (on in 0 until kinds) {
                    for (under in 0 until kinds) {
                        val pair = listOf(on, under).map { it % (layers + 1) }
                        if (pair.max() < layers && pair[0] != pair[1]) continue
                        reaches[((a.number * kinds + on) * classes.size + b.number) * kinds + under] = measured(a, on, b, under)
                    }
                }
            }
        }
    }

    private fun measured(a: SizeClass, on: Int, b: SizeClass, under: Int): Double {
        val net = a.nets.first()
        val other =
            b.nets.firstOrNull { it != net } ?: a.nets.firstOrNull { it != b.nets.first() }?.let { return measured(b, under, a, on) }
                ?: return UNKNOWN
        val mine = probe(a, net, on)
        val its = probe(b, other, under)
        return reach(mine, its.copper, its.radius).let { most -> its.hole?.let { maxOf(most, reach(mine, it, its.holeRadius)) } ?: most }
    }

    private fun probe(sizes: SizeClass, net: Int, kind: Int) =
        Probe(sizes, net, (kind % (layers + 1)).takeIf { it < layers }, local.takeIf { kind > layers })

    private fun reach(probe: Probe, item: RoutedItem, radius: Double): Double = reachOf(bench, probe, item) + radius

    private companion object {
        const val UNKNOWN = 0.0
    }
}

/** How far the middle of what [probe] stands for has to stay off the outline of [item], or -1 where it does not matter. */
internal fun reachOf(bench: RoutingBench, probe: Probe, item: RoutedItem): Double {
    val rules = bench.rules
    fun reach(part: RoutedItem, radius: Double): Double {
        val clearance = rules.clearance(item, part, isLenient = false)
        return if (clearance < 0) -1.0 else clearance + radius
    }
    val copper = reach(probe.copper, probe.radius)
    return probe.hole?.let { maxOf(copper, reach(it, probe.holeRadius)) } ?: copper
}

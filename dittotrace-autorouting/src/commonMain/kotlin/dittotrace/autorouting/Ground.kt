package dittotrace.autorouting

import dittotrace.board.view.PadItem
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.Box
import dittotrace.geometry.Shape
import dittotrace.routing.BoardRoutingRules
import dittotrace.routing.Keepout
import dittotrace.routing.LayerRange
import dittotrace.routing.RoutedItem
import dittotrace.routing.RoutingBench
import dittotrace.routing.Solid
import dittotrace.routing.isEdge
import dittotrace.work.forEachInParallel

/** What stands on the board before anything is routed, and what the routes of this work take up, for each class of sizes. */
internal class Ground(
    val lattice: Lattice,
    val classes: List<SizeClass>,
    val local: LocalRules.Map? = null,
    /** What stands on the board is the same as there, and the routes are at first. */
    like: Ground? = null,
    /** Whether it is counted which tracks run beside each other. */
    hasCompany: Boolean = like != null && like.company.isNotEmpty(),
    /** Whether [history] is that of [like], which neither of them changes any more. */
    hasSameHistory: Boolean = false,
) {
    /** Whose copper is near each place, for tracks: [FREE], the number of the one net that may be there, or [BLOCKED]. */
    val tracks: Array<Array<ShortArray>> = like?.tracks ?: Array(classes.size) { Array(lattice.layers) { ShortArray(lattice.size) } }
    val vias: Array<ShortArray> = like?.vias ?: Array(classes.size) { ShortArray(lattice.size) }

    /** How often routes of this work are too close to each place for another net. */
    val trackUse: Array<Array<ShortArray>> = Array(classes.size) { number ->
        Array(lattice.layers) { like?.trackUse[number]?.get(it)?.copyOf() ?: ShortArray(lattice.size) }
    }
    val viaUse: Array<ShortArray> = Array(classes.size) { like?.viaUse[it]?.copyOf() ?: ShortArray(lattice.size) }

    /** How much more a place costs because routes were in each other's way there before. */
    val history: Array<ShortArray> = like?.history?.takeIf { hasSameHistory }
        ?: Array(lattice.layers + 1) { like?.history[it]?.copyOf() ?: ShortArray(lattice.size) }

    /** For each layer and place how many tracks are right beside it, as [Company] counts them. Empty where nothing asks for that. */
    val company: List<IntArray> =
        like?.company?.map { it.copyOf() } ?: List(if (hasCompany) lattice.layers else 0) { IntArray(lattice.size) }

    /** The vias that [sizes] has at the place [at]. */
    fun viaAt(at: Int, sizes: SizeClass) = sizes.localVia?.takeIf { local != null && at in local } ?: sizes.via

    companion object {
        const val FREE: Short = 0
        const val BLOCKED: Short = -1
    }
}

/** A shape that keeps the nets other than [owner] at a distance of [reach]. */
private class Barrier(
    val shape: Shape,
    val reach: Double,
    val owner: Short,
    val extra: Int = HARD,
    val where: Where = Where.EVERYWHERE,
    val isEdge: Boolean = false,
) {
    /** Whether it can be pushed out, for [extra] more than others. */
    val isYielding: Boolean get() = extra >= 0

    /** Which places it is about, by whether local rules hold there. */
    enum class Where { EVERYWHERE, LOCAL, ELSEWHERE }

    companion object {
        const val HARD = -1
    }
}

/** Draws all that is on the board of [bench] on [ground]. [numberOf] gives the number of a net that is routed, or 0. */
internal class Surveyor(
    private val bench: RoutingBench,
    private val ground: Ground,
    private val task: Task,
    private val local: LocalRules?,
    private val numberOf: (Int) -> Int,
) {
    private val rules get() = bench.rules
    private val layers = ground.lattice.layers

    /** For each class what is in the way on each layer, then what is in the way of vias. */
    private val barriers = List(ground.classes.size * (layers + 1)) { ArrayList<Barrier>() }

    fun survey() {
        val usual = probes(null)
        val locals = if (ground.local == null) null else probes(local)
        val farthest = bench.world.largestClearance + ground.classes.maxOf { maxOf(it.widest, it.via.diameters.first()) } + SPARE
        for (item in bench.world.all) {
            val box = boxOf(item)?.inflated(farthest)
            if (item.isVirtual || box?.intersects(ground.lattice.box) == false) continue
            if (locals == null || !isNearLocal(box)) {
                look(item, usual, Barrier.Where.EVERYWHERE)
            } else {
                look(item, usual, Barrier.Where.ELSEWHERE)
                look(item, locals, Barrier.Where.LOCAL)
            }
        }
        forEachInParallel(barriers.size, { Painter(ground.lattice) to Runs() }) { (painter, runs), i ->
            for (barrier in barriers[i]) {
                runs.clear()
                painter.paint(barrier.shape, barrier.reach, i % (layers + 1) != layers, runs)
                put(i, barrier, runs)
            }
        }
        if (task.isGenerous) giveRoom()
        spareSpokes()
        sparePads()
    }

    /** Makes places dearer the nearer they are to what tracks have to keep off, so that they take ways with room where there are any. */
    private fun giveRoom() {
        forEachInParallel(layers, { Painter(ground.lattice) to Runs() }) { (painter, runs), layer ->
            for (barrier in barriers[layer]) {
                if (!barrier.isYielding && barrier.where != Barrier.Where.ELSEWHERE) giveRoom(barrier, ground.history[layer], painter, runs)
            }
        }
    }

    private fun giveRoom(barrier: Barrier, prices: ShortArray, painter: Painter, runs: Runs) {
        val width = ground.lattice.width
        for ((spare, price) in if (barrier.isEdge) EDGE_ROOM else ROOM) {
            runs.clear()
            painter.paint(barrier.shape, barrier.reach + spare, true, runs)
            runs.forEach { y, from, to ->
                for (at in y * width + from..y * width + to) prices[at] = maxOf(prices[at].toInt(), price).toShort()
            }
        }
    }

    private fun isNearLocal(box: Box?): Boolean = box == null || ground.local?.isIn(ground.lattice.window(box)) == true

    private fun look(item: RoutedItem, probes: List<List<List<Probe>>>, where: Barrier.Where) {
        for (sizes in ground.classes) for (kind in 0..layers) look(item, sizes, kind, probes[sizes.number][kind], where)
    }

    /** Puts [barrier], which takes up [all], on the [kind] of maps. */
    private fun put(kind: Int, barrier: Barrier, all: Runs) {
        val local = ground.local.takeIf { barrier.where != Barrier.Where.EVERYWHERE }
        val runs = if (local == null) all else Runs().also { local.cut(all, barrier.where == Barrier.Where.LOCAL, it) }
        val number = kind / (layers + 1)
        val layer = kind % (layers + 1)
        val map = if (layer == layers) ground.vias[number] else ground.tracks[number][layer]
        if (barrier.isYielding) use(kind, runs, barrier.extra) else map.claim(runs, barrier.owner, ground.lattice.width)
    }

    /** Notes that something is on [runs] for the [kind] of maps that can be pushed out. */
    private fun use(kind: Int, runs: Runs, extra: Int) {
        val number = kind / (layers + 1)
        val layer = kind % (layers + 1)
        val width = ground.lattice.width
        val map = if (layer == layers) ground.viaUse[number] else ground.trackUse[number][layer]
        runs.forEach { y, from, to -> for (at in y * width + from..y * width + to) map[at]++ }
        // What it costs more is the same for all classes.
        if (extra == 0 || number > 0) return
        val history = ground.history[layer]
        runs.forEach { y, from, to ->
            for (at in y * width + from..y * width + to) history[at] = minOf(history[at] + extra, MOST_EXTRA).toShort()
        }
    }

    /** Makes the places dear where tracks would cut the spokes that join pads to the zones around them. */
    private fun spareSpokes() {
        val facts = rules.book.facts
        val zones = facts.zones.filter { it.item.rule == null && it.item.teardrop == null && it.net > 0 }.groupBy { it.net }
        val painter = Painter(ground.lattice)
        facts.view.forEach { pad ->
            if (pad is PadItem) for (zone in zones[pad.net].orEmpty()) if (zone.box.intersects(pad.box)) spareSpokes(pad, zone, painter)
        }
    }

    private fun spareSpokes(pad: PadItem, zone: ZoneItem, painter: Painter) {
        val reach = zone.item.style.let { it.thermalGap + it.spokeWidth }.toDouble()
        val width = ground.lattice.width
        for (layer in 0 until layers) {
            val on = rules.numbers.layer(layer)
            val shape = (if (on in pad.layers && on in zone.layers) pad.shape(on) else null) ?: continue
            val runs = Runs()
            painter.paint(shape, reach, true, runs)
            runs.forEach { y, from, to ->
                ground.history[layer].fill((SPOKE_COST * task.effort.care).toShort(), y * width + from, y * width + to + 1)
            }
        }
    }

    /**
     * Makes vias dear in large pads, as their holes draw the solder off. There are pads that can be joined
     * in no other way, such as those under chips, so they are not shut.
     */
    private fun sparePads() {
        val painter = Painter(ground.lattice)
        val width = ground.lattice.width
        val prices = ground.history[layers]
        val reach = ground.classes.maxOf { it.drillRadius } + 2 * PAD_TO_VIA
        for (item in bench.world.all) {
            if (item !is Solid || !item.isRoutable || numberOf(item.net) == 0) continue
            val runs = Runs()
            painter.paint(item.shape(item.layers.start) ?: continue, reach, false, runs)
            runs.forEach { y, from, to -> prices.fill(IN_PAD_COST, y * width + from, y * width + to + 1) }
        }
    }

    /** Two of them, so that there is one for another net than that of whatever is asked about. */
    private fun probes(local: LocalRules?): List<List<List<Probe>>> = ground.classes.map { sizes ->
        List(layers + 1) { kind -> sizes.nets.take(2).map { Probe(sizes, it, kind.takeIf { it < layers }, local) } }
    }

    private fun boxOf(item: RoutedItem): Box? =
        listOfNotNull(item.shape(item.layers.start), item.hole?.shape(0)).map { it.box }.reduceOrNull(Box::merged)

    private fun look(item: RoutedItem, sizes: SizeClass, kind: Int, probes: List<Probe>, where: Barrier.Where) {
        val isVia = kind == layers
        val owner = ownerOf(item)
        val target = barriers[sizes.number * (layers + 1) + kind]
        fun add(shape: Shape, reach: Double, by: Short, extra: Int) {
            if (reach >= 0) target += Barrier(shape, reach, by, extra, where, item.isEdge)
        }
        if (isVia && owner != Ground.BLOCKED) {
            keepOwnVias(item, sizes, probes[0]) { shape, reach -> add(shape, reach, Ground.BLOCKED, Barrier.HARD) }
        }
        val probe = probes.firstOrNull { it.net != item.net } ?: return
        val seen = if (isVia) LayerRange.of(0, layers - 1) else LayerRange.of(kind)
        val extra = extraFor(item, owner)
        val shape = if (item.layers.overlaps(seen)) item.shape(maxOf(item.layers.start, seen.start)) else null
        if (shape != null) add(shape, reachOfCopper(item, probe, seen), owner, extra)
        val hole = item.hole?.takeIf { it.layers.overlaps(seen) }
        if (hole != null) add(hole.shape(0), reachOf(bench, probe, hole), owner, extra)
    }

    private fun ownerOf(item: RoutedItem): Short = numberOf(item.net).toShort().let { if (it == Ground.FREE) Ground.BLOCKED else it }

    /** What it costs more to push [item] out, or [Barrier.HARD] where that can not be done. */
    private fun extraFor(item: RoutedItem, owner: Short): Int {
        val isYielding = owner == Ground.BLOCKED && task.force?.yielding(item) != null
        return if (isYielding) task.force.extra(item) else Barrier.HARD
    }

    /** How far from [item] itself the middle of what [probe] stands for has to be, or less than 0 where it may be anywhere. */
    private fun reachOfCopper(item: RoutedItem, probe: Probe, seen: LayerRange): Double = when (rules.keepout(item, probe.copper)) {
        Keepout.FORBIDS -> probe.radius
        Keepout.ALLOWS -> -1.0
        Keepout.NONE -> if (rules.hasCopper(item, seen) && !isInNetTie(item)) reachOf(bench, probe, item) else -1.0
    }

    /** The drawings of a net tie join its nets, so they are in nobody's way here. What is laid is checked again anyway. */
    private fun isInNetTie(item: RoutedItem): Boolean = item.net <= 0 && rules.isInNetTie(item)

    /** Keeps vias out of small pads of their own net, where they would take the solder, and off its holes. */
    private fun keepOwnVias(item: RoutedItem, sizes: SizeClass, probe: Probe, add: (Shape, Double) -> Unit) {
        val hole = item.hole
        if (hole != null) {
            add(hole.shape(0), sizes.holeToHole + probe.holeRadius)
        }
        if (item is Solid && item.isRoutable) {
            val shape = item.shape(item.layers.start) ?: return
            val isLarge = minOf(shape.box.width, shape.box.height) > LARGE_PAD * 2 * probe.radius
            if (!isLarge) add(shape, probe.radius + PAD_TO_VIA)
        }
    }

    companion object {
        /** How many vias wide a pad is that can have vias in it. */
        private const val LARGE_PAD = 2.5

        /** How much more than the largest clearance things may have to be apart, for the solder mask. */
        private const val SPARE = 1_000_000

        /** How far vias are kept from pads of their own net, in nanometres. */
        const val PAD_TO_VIA = 50_000

        /** What a via in a large one of these costs more. */
        private const val IN_PAD_COST: Short = 4000
        private const val SPOKE_COST = 30

        /** How much farther off than it has to be a track is better, in nanometres, and what each step costs that is nearer. */
        private val ROOM = listOf(150_000 to 2)

        /** The same at the edge, where more is wanted, as the cut is never quite where it is drawn. */
        private val EDGE_ROOM = listOf(240_000 to 7, 480_000 to 3, 720_000 to 1)
        private const val MOST_EXTRA = 4000
    }
}

/** Notes on this map, whose rows have [width] places, that [owner] keeps others from the places in [runs]. */
private fun ShortArray.claim(runs: Runs, owner: Short, width: Int) = runs.forEach { y, from, to ->
    for (i in y * width + from..y * width + to) this[i] = shared(this[i], owner)
}

/** What a place is where both [first] and [second] keep others off. */
private fun shared(first: Short, second: Short): Short = if (first == Ground.FREE || first == second) second else Ground.BLOCKED

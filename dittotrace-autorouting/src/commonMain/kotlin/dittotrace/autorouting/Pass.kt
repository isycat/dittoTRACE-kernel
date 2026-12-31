package dittotrace.autorouting

import dittotrace.board.ItemKey
import dittotrace.board.Pad
import dittotrace.board.Via
import dittotrace.board.connectivity.Gap
import dittotrace.board.connectivity.NetWiring
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.PadItem
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.intersection
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.routing.BoardLayerNumbers
import dittotrace.routing.NoNet
import dittotrace.routing.RoutingBench
import dittotrace.work.Room
import dittotrace.work.StopSign
import dittotrace.work.mapInParallel
import kotlin.random.Random

/** What one pass is to do. */
internal class Task(
    private val scope: Scope,
    val nets: Collection<Int>,
    /** Nothing is laid out of this, unless it is empty. */
    val area: Box,
    val effort: Effort,
    /** Pads that too few spokes join to a zone, with the layer: they get a track into it. */
    val starved: Map<ItemKey, Layer> = emptyMap(),
    /** What may be pushed out, or null where nothing may. */
    val force: Force? = null,
    /** The layers that tracks can be on, or null for all that they usually can. */
    val layers: LayerSet? = scope.options.layers,
    /** For nets that need short ways, how much of what places cost others they pay, in percent. */
    val shares: Map<Int, Int> = emptyMap(),
    val pace: Pace = Pace.HASTY,
    private val neatness: Neatness = Neatness.BUNDLED,
) {
    val options: AutoRouteOptions get() = scope.options

    /** For the places of the lattices that are worked on at the same time. */
    val room: Room get() = scope.room

    val isMiddling: Boolean get() = scope.isMiddling

    private val mayBeNeat: Boolean get() = pace == Pace.THRIFTY && !isMiddling

    /** Whether tracks are to be straight and to have room, though that takes some. Boards with many joints would need more vias for it. */
    val isGenerous: Boolean get() = mayBeNeat && neatness != Neatness.PLAIN

    /** Whether tracks that go the same way are to be right beside each other. */
    val isBundled: Boolean get() = mayBeNeat && neatness == Neatness.BUNDLED

    /** Whether it is part of so much work that dear vias would take far too long. */
    val isLarge: Boolean get() = scope.isLarge

    fun gapsOf(wiring: NetWiring): List<Gap> = scope.gapsOf(wiring)

    /** Layers where tracks are better not. */
    val planes: LayerSet get() = scope.planes

    /** How many vias the board may have then. */
    val mostVias: Int get() = scope.mostVias

    fun feeding(starved: Map<ItemKey, Layer>): Task = Task(scope, nets, area, effort, starved)

    fun sharing(shares: Map<Int, Int>, pace: Pace): Task = Task(scope, nets, area, effort, shares = shares, pace = pace)

    /** The same with less [Neatness], from the neatest on, or nothing where it is plain already. */
    fun plainer(): List<Task> = Neatness.entries.filter { mayBeNeat && it > neatness }
        .map { Task(scope, nets, area, effort, shares = shares, pace = pace, neatness = it) }

    fun forcing(force: Force, layers: LayerSet? = this.layers): Task = Task(scope, nets, area, effort, force = force, layers = layers)
}

/** How much is given for a look that is easy to follow. The more it is, the more likely something finds no room on a dense board. */
internal enum class Neatness {
    /** Tracks are straight, keep off other things, and go side by side where they go the same way. */
    BUNDLED,

    /** Tracks are straight and keep off other things. */
    STRAIGHT,

    /** Tracks take the shortest ways. */
    PLAIN,
}

/** How much time a pass may take. */
internal enum class Pace {
    /** As little as can be. What is left open is mended later, or is tried again some other way. */
    HASTY,

    /** What it takes to have all fit, as room is short. */
    STEADY,

    /** What it takes to have few vias too. */
    THRIFTY,
}

/** How much work is put into a pass. */
internal class Effort(
    /** How many places there are, at most, for each track and the gap beside it. */
    val fineness: Int = USUAL_FINENESS,
    /** How much is put up with to keep off the spokes that join pads to zones. */
    val care: Int = 1,
) {
    /** Whether it matters more to be done soon than to find the shortest ways. */
    val isHasty: Boolean get() = care == 1

    companion object {
        const val USUAL_FINENESS = 2
    }
}

/** Routes some nets on the board of [book] once, and leaves all else there as it is. */
internal class Pass(
    private val book: RuleBook,
    private val task: Task,
    private val stop: StopSign,
    private val random: Random,
    /** Shown now and then what is laid so far. */
    private val hear: ((Glimpse) -> Unit)? = null,
) {
    private val board = book.facts.board

    /** The rules with the board as it is then. */
    fun run(): RuleBook {
        val connectivity = book.facts.connectivity.value
        val starved = task.starved.keys.flatMapTo(HashSet()) { key -> connectivity.nodes(key).map { it.net } }
        val nets = task.nets.toSet() + starved
        // Nets have other numbers once a board was saved and opened again. What comes of it is not to depend on that.
        val wirings = nets.map(connectivity::wiring).filter { task.gapsOf(it).isNotEmpty() || it.net in starved }
            .sortedBy { board.nets.name(it.net) }
        if (wirings.isEmpty() || stop.isUp()) return book
        val bench = RoutingBench(book, task.area.takeIf { !it.isEmpty })
        val sizes = SizeClasses(bench, book.facts, wirings.map { it.net })
        val local = LocalRules.of(bench, sizes.all)
        val lattice = lattice(sizes, bench, local)
        val need = lattice.size.toLong() * lattice.layers * sizes.all.size
        return task.room.with(need) { routed(wirings, bench, sizes, local, lattice) }
    }

    private fun routed(wirings: List<NetWiring>, bench: RoutingBench, sizes: SizeClasses, local: LocalRules?, lattice: Lattice): RuleBook {
        val ground = Ground(lattice, sizes.all, local?.Map(lattice), hasCompany = task.isBundled)
        val numbers = wirings.withIndex().associate { (i, wiring) -> wiring.net to i + 1 }
        Surveyor(bench, ground, task, local) { numbers[it] ?: 0 }.survey()
        val terminals = Terminals(bench, ground, task)
        val plans = wirings.mapNotNull { terminals.plan(it, numbers.getValue(it.net), sizes.of.getValue(it.net)) }
        for (plan in plans) plan.share = task.shares[plan.net] ?: Pressure.WHOLE
        val distances = Distances(bench, sizes.all, lattice.layers, local)
        val best = laid(Draft(ground, plans), bench, distances)
        val weaver = weaver(bench, best.ground)
        best.plans.forEach(weaver::lay)
        weaver.tidy(isEndsOnly = task.isBundled)
        if (weaver.branch.added.isEmpty()) return book
        return book.after(bench.boardWith(weaver.branch, random))
    }

    /** What the ways for all nets are looked for on. */
    private class Draft(val ground: Ground, val plans: List<NetPlan>)

    /** Finds ways for all nets of [first], which are on what it gives. */
    private fun laid(first: Draft, bench: RoutingBench, distances: Distances): Draft {
        val isTwice = task.isGenerous && first.ground.lattice.layers > 1
        if (isTwice && task.force == null) {
            val (draft, negotiation) = better(first, bench, distances)
            negotiation.finish()
            return draft
        }
        val negotiation = negotiation(bench, first, distances, isTurned = false)
        if (task.force != null) {
            negotiation.force(Force.PRICE)
        } else {
            negotiation.start()
            negotiation.finish()
        }
        return first
    }

    /**
     * What comes of [first] with one direction of tracks on each layer or with the other, whichever is better. It matters much for the look
     * and the vias, and shows once all have found a way. The other one is let go of here, as it takes much memory.
     */
    private fun better(first: Draft, bench: RoutingBench, distances: Distances): Pair<Draft, Negotiation> {
        val copy = Ground(first.ground.lattice, first.ground.classes, first.ground.local, first.ground)
        val drafts = listOf(first, Draft(copy, first.plans.map(NetPlan::copy)))
        val both = drafts.mapIndexed { i, draft -> negotiation(bench, draft, distances, isTurned = i == 1) }
        both[1].glimpses?.isOn = false
        val costs = mapInParallel(both.size) { both[it].start() }
        val best = if (costs[1] < costs[0]) 1 else 0
        both.forEachIndexed { i, one -> one.glimpses?.isOn = i == best }
        return drafts[best] to both[best]
    }

    private fun negotiation(bench: RoutingBench, draft: Draft, distances: Distances, isTurned: Boolean): Negotiation {
        val glimpses = hear?.let { Glimpses({ glimpse(bench, draft.ground, draft.plans) }, it) }
        return Negotiation(draft.ground, costs(draft.ground.lattice, isTurned), distances, draft.plans, stop, task.pace, glimpses)
    }

    private fun weaver(bench: RoutingBench, ground: Ground) = Weaver(bench, ground, task.mostVias - board.all<Via>().size, task.force)

    /** What there is of [plans] now. Leaves them as they are, and takes nothing from [random], so that what comes of the pass stays the same. */
    private fun glimpse(bench: RoutingBench, ground: Ground, plans: List<NetPlan>): Glimpse {
        val weaver = weaver(bench, ground)
        val open = plans.sumOf { it.missing.size - weaver.lay(it) }
        return Glimpse(bench.boardWith(weaver.branch, Random.Default), open, weaver.viaCount)
    }

    private fun lattice(sizes: SizeClasses, bench: RoutingBench, local: LocalRules?): Lattice {
        val layers = bench.rules.numbers.count
        var box = Box.EMPTY
        for (item in bench.world.all) {
            if (item.net != NoNet.NEVER || item.parent?.item?.let { it is Pad } == true) {
                box = box.merged(item.shape(item.layers.start)?.box ?: continue)
            }
        }
        box = box.inflated(MARGIN)
        // The way round a cut-out can be farther off than anything that is to be joined.
        book.facts.view.forEach { if (Layer.EDGE_CUTS in it.layers) box = box.merged(it.box) }
        box = box.let { all -> if (task.area.isEmpty) all else all.intersection(task.area) }
        val main = sizes.all.maxBy { it.nets.size }
        val step = main.widths[0] + bench.sizes(main.nets.first(), 0).clearance.let { minOf(it, local?.clearance ?: it) }
        val pitch = (task.effort.fineness downTo 2).map { step / it }.firstOrNull {
            (box.width / it) * (box.height / it) * layers * sizes.all.size <= MOST_PLACES
        } ?: (step / 2)
        return Lattice.over(box, pitch, through(pitch), layers)
    }

    /** The point whose lattice has the middles of the most small pads on it. */
    private fun through(pitch: Int): Point {
        val across = HashMap<Int, Int>()
        val down = HashMap<Int, Int>()
        book.facts.view.forEach { item ->
            if (item is PadItem && minOf(item.box.width, item.box.height) < SMALL_PAD * pitch) {
                across.merge(item.placed.at.x.mod(pitch))
                down.merge(item.placed.at.y.mod(pitch))
            }
        }
        return Point(across.most, down.most)
    }

    private val Map<Int, Int>.most: Int get() = entries.maxWithOrNull(compareBy({ it.value }, { -it.key }))?.key ?: 0

    private fun HashMap<Int, Int>.merge(key: Int) {
        this[key] = (this[key] ?: 0) + 1
    }

    private fun costs(lattice: Lattice, isTurned: Boolean): Costs {
        val layers = BoardLayerNumbers(lattice.layers).let { numbers -> List(lattice.layers, numbers::layer) }
        val length = when (task.options.aim) {
            AutoRouteOptions.Aim.FEWER_VIAS -> SPARED_VIA
            AutoRouteOptions.Aim.BALANCED -> when {
                task.options.mostVias != null -> SPARED_VIA
                task.isLarge -> VIA_ON_LARGE
                task.pace == Pace.THRIFTY -> if (task.isMiddling) VIA_ON_MIDDLING else FIRST_VIA
                else -> USUAL_VIA
            }
            AutoRouteOptions.Aim.SHORTER_TRACKS -> CHEAP_VIA
        }
        val alone = if (task.isBundled) ALONE else 0
        val share = VIA_SHARES_OF[task.effort.care % VIA_SHARES_OF.size]
        return Costs(
            via = minOf(length / VIA_SHARES * share / lattice.pitch * (Costs.STEP + alone), DEAREST_VIA),
            steps = steps(layers, isTurned),
            isOpen = BooleanArray(layers.size) {
                task.layers?.contains(layers[it]) ?: !board.layers.use(layers[it]).isPlane
            },
            stepAhead = if (task.effort.isHasty) Costs.HASTY_STEP else Costs.STEP,
            isStraight = task.isGenerous,
            alone = alone,
        )
    }

    /** What steps along and up cost on [layers], the other way round if it [isTurned]. Tracks have other directions from one layer to the next one that is used much. */
    private fun steps(layers: List<Layer>, isTurned: Boolean): List<Pair<Int, Int>> {
        var number = (if (task.effort.isHasty) 0 else task.effort.care) + if (isTurned) 1 else 0
        return layers.map { layer ->
            val step = Costs.STEP + if (layer in task.planes) ON_PLANE else 0
            val isUpright = (if (layer in task.planes) number else number++) % 2 == 1
            if (isUpright) step + ACROSS to step else step to step + ACROSS
        }
    }

    private companion object {
        const val MARGIN = 1_000_000
        const val MOST_PLACES = Scope.MOST_PLACES

        /** Pads narrower than so many places need the lattice to go through their middles. */
        const val SMALL_PAD = 6

        /** Vias are dearer in one attempt and cheaper in the next, so that each finds other ways. The first one is not used at first. */
        const val VIA_SHARES = 10
        val VIA_SHARES_OF = intArrayOf(5, 10, 15, 10)

        /**
         * How much longer a track may be to save a via, in nanometres, where all is laid at once. That it may be much longer does not make
         * tracks longer on the whole, as it brings nets to go one way on one side of the board and the other way on the other one.
         */
        const val FIRST_VIA = 24_000_000

        const val VIA_ON_MIDDLING = 10_000_000

        /** The same where little is laid beside much else, which takes long if vias are dear. */
        const val USUAL_VIA = 6_000_000

        /** The same on large boards, where dear vias leave many tracks without room, which takes long to set right. */
        const val VIA_ON_LARGE = 2_000_000

        const val DEAREST_VIA = Costs.MOST / 2
        const val SPARED_VIA = 32_000_000
        const val CHEAP_VIA = 700_000

        /** What a step costs on top that has no track of another net right beside it, so that those that go the same way make bundles. */
        const val ALONE = 3

        /** What a step costs on top that goes across the direction of most tracks on its layer. */
        const val ACROSS = 3

        /** The same on a layer that is a plane of some other net, as each track there cuts a slit into it. */
        const val ON_PLANE = 10
    }
}

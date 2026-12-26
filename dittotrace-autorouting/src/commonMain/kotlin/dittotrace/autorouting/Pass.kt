package dittotrace.autorouting

import dittotrace.board.BoardLayers
import dittotrace.board.ItemKey
import dittotrace.board.Pad
import dittotrace.board.Via
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.PadItem
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.intersection
import dittotrace.model.Layer
import dittotrace.routing.BoardLayerNumbers
import dittotrace.routing.NoNet
import dittotrace.routing.RoutingBench
import dittotrace.work.StopSign
import kotlin.random.Random

/** What one pass is to do. */
internal class Task(
    val nets: Collection<Int>,
    val options: AutoRouteOptions,
    /** Nothing is laid out of this, unless it is empty. */
    val area: Box,
    /** How many vias the board may have then. */
    val mostVias: Int,
    /** How many places there are, at most, for each track and the gap beside it. */
    val fineness: Int,
    /** How much is put up with to keep off the spokes that join pads to zones. */
    val care: Int,
    /** Whether it matters more to be done soon than to find the shortest ways. */
    val isHasty: Boolean,
    /** Pads that too few spokes join to a zone, with the layer: they get a track into it. */
    val starved: Map<ItemKey, Layer> = emptyMap(),
    /** What may be pushed out, or null where nothing may. */
    val force: Force? = null,
) {
    fun feeding(starved: Map<ItemKey, Layer>): Task = Task(nets, options, area, mostVias, fineness, care, isHasty, starved)

    fun forcing(force: Force): Task = Task(nets, options, area, mostVias, fineness, care, isHasty, force = force)
}

/** Routes some nets on the board of [book] once, and leaves all else there as it is. */
internal class Pass(private val book: RuleBook, private val task: Task, private val stop: StopSign, private val random: Random) {
    private val board = book.facts.board
    private var mark = kotlin.time.TimeSource.Monotonic.markNow()

    private fun note(text: String) {
        if (Tuning["notes", 1.0] > 0 && (task.area.isEmpty || Tuning["notes", 1.0] > 1)) println("   $text ${mark.elapsedNow().inWholeMilliseconds} ms")
        mark = kotlin.time.TimeSource.Monotonic.markNow()
    }

    /** The rules with the board as it is then. */
    fun run(): RuleBook {
        val connectivity = book.facts.connectivity.value
        val starved = task.starved.keys.flatMapTo(HashSet()) { key -> connectivity.nodes(key).map { it.net } }
        val nets = task.nets.toSet() + starved
        val wirings = nets.map(connectivity::wiring).filter { it.gaps.isNotEmpty() || it.net in starved }.sortedBy { it.net }
        if (wirings.isEmpty() || stop.isUp()) return book
        val bench = RoutingBench(book)
        note("world")
        val sizes = SizeClasses(bench, book.facts, wirings.map { it.net })
        val lattice = lattice(sizes, bench)
        val ground = Ground(lattice, sizes.all)
        note("lattice ${lattice.width} x ${lattice.height} x ${lattice.layers}, pitch ${lattice.pitch}, classes ${sizes.all.size}")
        val numbers = wirings.withIndex().associate { (i, wiring) -> wiring.net to i + 1 }
        Surveyor(bench, ground, task) { numbers[it] ?: 0 }.survey()
        note("survey")
        val terminals = Terminals(bench, ground, task.starved)
        val plans = wirings.mapNotNull { terminals.plan(it, numbers.getValue(it.net), sizes.of.getValue(it.net)) }
        val distances = Distances(bench, sizes.all, lattice.layers)
        note("terminals")
        val negotiation = Negotiation(ground, costs(lattice), distances, plans, stop) {
            note("round ${it.number}: ${it.clashes} clashes, ${it.open} open")
        }
        if (task.force == null) negotiation.run() else negotiation.force(Force.PRICE)
        val weaver = Weaver(bench, ground, task.mostVias - board.all<Via>().size, task.force)
        plans.forEach(weaver::lay)
        note("laid, refused ${weaver.refused}")
        weaver.tidy()
        note("tidied")
        return book.after(bench.boardWith(weaver.branch, random))
    }

    private fun lattice(sizes: SizeClasses, bench: RoutingBench): Lattice {
        val layers = bench.rules.numbers.count
        var box = Box.EMPTY
        for (item in bench.world.all) if (item.net != NoNet.NEVER || item.parent?.item?.let { it is Pad } == true) {
            box = box.merged(item.shape(item.layers.start)?.box ?: continue)
        }
        box = box.inflated(MARGIN).let { all -> if (task.area.isEmpty) all else all.intersection(task.area) }
        val main = sizes.all.maxBy { it.nets.size }
        val step = main.widths[0] + bench.sizes(main.nets.first(), 0).clearance
        val pitch = (task.fineness downTo 2).map { step / it }.firstOrNull {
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

    private fun costs(lattice: Lattice): Costs {
        val layers = BoardLayerNumbers(lattice.layers).let { numbers -> List(lattice.layers, numbers::layer) }
        val length = when (task.options.aim) {
            AutoRouteOptions.Aim.FEWER_VIAS -> SPARED_VIA
            AutoRouteOptions.Aim.BALANCED -> if (task.options.mostVias == null) USUAL_VIA else SPARED_VIA
            AutoRouteOptions.Aim.SHORTER_TRACKS -> CHEAP_VIA
        }
        return Costs(
            via = (length / VIA_SHARES * VIA_SHARES_OF[task.care % VIA_SHARES_OF.size] / lattice.pitch * Costs.STEP).coerceAtMost(Costs.MOST / 4),
            across = ACROSS,
            isUpright = BooleanArray(layers.size) { (it + if (task.isHasty) 0 else task.care) % 2 == 1 },
            isOpen = BooleanArray(layers.size) {
                task.options.layers?.contains(layers[it]) ?: (board.layers.use(layers[it]) != BoardLayers.Use.POWER)
            },
            stepAhead = if (task.isHasty) Costs.HASTY_STEP else Costs.STEP,
        )
    }

    private companion object {
        const val MARGIN = 1_000_000
        const val MOST_PLACES = 60_000_000L

        /** Pads narrower than so many places need the lattice to go through their middles. */
        const val SMALL_PAD = 6

        /** Vias are dearer in one attempt and cheaper in the next, so that each finds other ways. The first of these is not used at first. */
        const val VIA_SHARES = 10
        val VIA_SHARES_OF = intArrayOf(5, 10, 15, 10)

        /** How much longer a track may be to save a via, in nanometres. */
        val USUAL_VIA = Tuning["via", 2_000_000.0].toInt()
        const val SPARED_VIA = 8_000_000
        const val CHEAP_VIA = 700_000

        /** What a step costs on top that goes across the direction of most tracks on its layer. */
        val ACROSS = Tuning["across", 3.0].toInt()
    }
}

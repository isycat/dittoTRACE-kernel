package dittotrace.autorouting

import dittotrace.board.Board
import dittotrace.board.BoardLayers
import dittotrace.board.Pad
import dittotrace.board.connectivity.NetWiring
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.PadItem
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.intersection
import dittotrace.model.LayerSet
import dittotrace.routing.NoNet
import dittotrace.routing.RoutingBench
import dittotrace.work.StopSign
import kotlin.random.Random

/** What one pass is to do. */
internal class Task(
    val nets: Collection<Int>,
    val layers: LayerSet?,
    /** Nothing is laid out of this, unless it is empty. */
    val area: Box = Box.EMPTY,
    /** How many places there are, at most, for each track and the gap beside it. */
    val fineness: Int = 4,
)

/** Routes some nets on the board of [book] once, and leaves all else there as it is. */
internal class Pass(private val book: RuleBook, private val task: Task, private val stop: StopSign, private val random: Random) {
    private val board = book.facts.board
    private var mark = kotlin.time.TimeSource.Monotonic.markNow()

    private fun note(text: String) {
        if (Tuning["notes", 1.0] > 0 && (task.area.isEmpty || Tuning["notes", 1.0] > 1)) println("   $text ${mark.elapsedNow().inWholeMilliseconds} ms")
        mark = kotlin.time.TimeSource.Monotonic.markNow()
    }

    fun run(): Board {
        val connectivity = book.facts.connectivity.value
        val wirings = task.nets.map(connectivity::wiring).filter { it.gaps.isNotEmpty() }.sortedBy { it.net }
        if (wirings.isEmpty()) return board
        val bench = RoutingBench(book)
        note("world")
        val sizes = SizeClasses(bench, book.facts, wirings.map { it.net })
        val lattice = lattice(sizes, bench)
        val ground = Ground(lattice, sizes.all)
        note("lattice ${lattice.width} x ${lattice.height} x ${lattice.layers}, pitch ${lattice.pitch}, classes ${sizes.all.size}")
        val numbers = wirings.withIndex().associate { (i, wiring) -> wiring.net to i + 1 }
        Surveyor(bench, ground) { numbers[it] ?: 0 }.survey()
        note("survey")
        val terminals = Terminals(bench, ground)
        val plans = wirings.mapNotNull { terminals.plan(it, numbers.getValue(it.net), sizes.of.getValue(it.net)) }
        val distances = Distances(bench, sizes.all, lattice.layers)
        note("terminals")
        Negotiation(ground, costs(lattice), distances, plans, stop, board.nets::name) {
            note("round ${it.number}: ${it.clashes} clashes, ${it.open} open")
        }.run()
        val weaver = Weaver(bench, ground)
        plans.forEach(weaver::lay)
        note("laid, refused ${weaver.refused}")
        weaver.tidy()
        note("tidied")
        return bench.boardWith(weaver.branch, random)
    }

    private fun lattice(sizes: SizeClasses, bench: RoutingBench): Lattice {
        val layers = bench.rules.numbers.count
        var box = Box.EMPTY
        for (item in bench.world.all) if (item.net != NoNet.NEVER || item.parent?.item?.let { it is Pad } == true) {
            box = box.merged(item.shape(item.layers.start)?.box ?: continue)
        }
        box = box.inflated(MARGIN).let { all -> if (task.area.isEmpty) all else all.intersection(task.area) }
        val main = sizes.all.filter { it.narrow != null || true }.maxBy { it.nets.size }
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
        val uses = List(lattice.layers) { board.layers.use(dittotrace.routing.BoardLayerNumbers(lattice.layers).layer(it)) }
        return Costs(
            via = (VIA_LENGTH / lattice.pitch * Costs.STEP).coerceAtMost(Costs.MOST / 4),
            across = IntArray(lattice.layers) { 3 },
            isUpright = BooleanArray(lattice.layers) { it % 2 == 1 },
            isOpen = BooleanArray(lattice.layers) {
                task.layers?.contains(dittotrace.routing.BoardLayerNumbers(lattice.layers).layer(it)) ?: (uses[it] != BoardLayers.Use.POWER)
            },
            extra = IntArray(lattice.layers),
        )
    }

    private companion object {
        const val MARGIN = 1_000_000
        const val MOST_PLACES = 60_000_000L

        /** Pads narrower than so many places need the lattice to go through their middles. */
        const val SMALL_PAD = 6
        const val VIA_LENGTH = 2_000_000
    }
}

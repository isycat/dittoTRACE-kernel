package dittotrace.board.checks

import dittotrace.board.ItemKey
import dittotrace.board.UnusedRings
import dittotrace.board.connectivity.Node
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.canChangeOthers
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TextForm
import dittotrace.geometry.Box
import dittotrace.model.Layer
import dittotrace.model.Severity
import dittotrace.work.Progress
import dittotrace.work.Stages
import dittotrace.work.StopSign
import dittotrace.work.mapInParallel

/**
 * All faults of a board under the rules of a book. After an edit, [after] makes the report of the new state from this one, with
 * work for what the edit touches. It says the same as a report from scratch.
 */
class BoardReport private constructor(internal val scope: CheckScope, private val found: List<Found>, val work: Work) {
    /**
     * How much was looked at for a report, to see that an edit costs no more than it has to: how often a check looked at an item,
     * the nets, the pieces of copper, and the checks of the board as a whole.
     */
    data class Work(val items: Int, val nets: Int, val pieces: Int, val wholeBoards: Int)

    val book: RuleBook get() = scope.book

    /** The faults, in an order that depends on nothing but the board. Those that the project accepts are marked. */
    val violations: List<Violation> by lazy { found.map { it.violation }.sortedWith(ORDER).accepting(book.settings.exclusions) }

    /**
     * The report for [book], which holds a later state of the same board, against the same [surroundings] or others. The zones are
     * taken as they are filled.
     */
    fun after(
        book: RuleBook,
        stop: StopSign = StopSign.NEVER,
        progress: Progress = Progress.NONE,
        surroundings: BoardSurroundings = scope.surroundings,
    ): BoardReport {
        val later = CheckScope(book, surroundings, scope)
        val stages = Stages(progress, WEIGHTS)
        val run = Run(later, stop, stages)
        val all = if (later.hasSameRules(scope)) run.changed(scope, found) else run.all()
        later.settle()
        return BoardReport(later, all, run.work).also { stages.end() }
    }

    /** Whether [after] works from what is known for a state with [book], and does not have to look at the whole board anew. */
    fun isKnownFor(book: RuleBook): Boolean = book.hasRulesOf(this.book)

    /** This as text, for [read] elsewhere. */
    fun toText(): String = ReportText(book).write(found, work)

    private class Run(private val scope: CheckScope, private val stop: StopSign, private val stages: Stages) {
        private val needed = ALL.indices.filter { i ->
            ALL[i].finds.any { scope.settings.severity(it) != Severity.IGNORED } && ALL[i].isNeeded(scope)
        }

        var work = Work(0, 0, 0, 0)
            private set

        fun all(): List<Found> {
            val items = ArrayList<PlacedItem>().also { list -> scope.view.forEach { list += it } }
            val checks = needed.filter { ALL[it] is ItemCheck }.toIntArray()
            prepare()
            return ofItems(items.map { it to checks }, null) + ofNets(scope.board.nets.table.handles.toList()) +
                ofPieces { ofCopper(needed.filter { ALL[it] is CopperCheck }) } + ofBoard(needed)
        }

        /** Makes what many threads would else wait for. */
        private fun prepare() {
            stages.begin(PREPARING)
            scope.connectivity
            scope.outline
            scope.routes
            scope.pairs
            scope.creepages
        }

        private fun ofItems(work: List<Pair<PlacedItem, IntArray>>, redone: Map<Int, Set<Int>>?): List<Found> {
            // Neighbours in the list often take alike time, so they go to a thread together.
            val chunks = work.chunked(CHUNK)
            this.work = this.work.copy(items = work.sumOf { it.second.size })
            stages.begin(ITEMS, chunks.size)
            return mapInParallel(chunks.size, { DeskSet(scope, redone) }) { desks, i ->
                stop.check()
                desks.take { chunks[i].forEach { (item, checks) -> checks.forEach { desks.check(it, item) } } }.also { stages.step() }
            }.flatten()
        }

        private fun ofNets(nets: List<Int>): List<Found> {
            val checks = needed.filter { ALL[it] is NetCheck }
            if (checks.isEmpty()) return emptyList()
            work = work.copy(nets = nets.size)
            stages.begin(NETS, nets.size)
            return mapInParallel(nets.size, { Desk(scope, null) }) { desk, i ->
                stop.check()
                val before = desk.found.size
                for (check in checks) {
                    desk.start(check, net = nets[i])
                    (ALL[check] as NetCheck).check(nets[i], desk)
                }
                stages.step()
                desk.found.subList(before, desk.found.size).toList()
            }.flatten()
        }

        /** All pieces of copper that [checks] look at, with the check. */
        private fun ofCopper(checks: List<Int>): List<Pair<Int, CopperPiece>> {
            if (checks.isEmpty()) return emptyList()
            val items = HashMap<Layer, ArrayList<PlacedItem>>()
            scope.view.forEach { item -> for (layer in item.layers and scope.copper) items.getOrPut(layer) { ArrayList() } += item }
            val work = checks.flatMap { check -> scope.copper.map { check to it } }
            return mapInParallel(work.size) { i ->
                stop.check()
                val (check, layer) = work[i]
                pieces(check, layer, scope).around(items[layer].orEmpty()).map { check to it }
            }.flatten()
        }

        private fun pieces(check: Int, layer: Layer, scope: CheckScope): CopperPieces =
            (ALL[check] as CopperCheck).let { CopperPieces(scope, layer, it.isByNet, it.reach(scope)) }

        /** What the checks of copper find in the [pieces] that are looked for here. */
        private fun ofPieces(pieces: () -> List<Pair<Int, CopperPiece>>): List<Found> {
            stages.begin(LOOKING_FOR_COPPER)
            // The largest go first, so that no thread is left with one at the end.
            val sorted = pieces().sortedByDescending { (_, piece) -> piece.items.size }
            work = work.copy(pieces = sorted.size)
            stages.begin(COPPER, sorted.size)
            return mapInParallel(sorted.size, { Desk(scope, null) }) { desk, i ->
                stop.check()
                val before = desk.found.size
                val (check, piece) = sorted[i]
                desk.start(check, piece = piece)
                (ALL[check] as CopperCheck).check(piece, desk)
                stages.step()
                desk.found.subList(before, desk.found.size).toList()
            }.flatten()
        }

        /** The pieces of copper that something under [handles] is or was in, by check and layer, as they are now and as they were. */
        private fun touchedPieces(checks: List<Int>, older: CheckScope, handles: Set<Int>): List<TouchedPieces> {
            fun CheckScope.itemsOn(layer: Layer): List<PlacedItem> = handles.flatMap { handle ->
                val item = view[ItemKey(handle)]
                if (item is FootprintItem) item.parts else listOfNotNull(item)
            }.filter { layer in it.layers }
            val work = checks.flatMap { check -> (scope.copper or older.copper).map { check to it } }
            return mapInParallel(work.size) { i ->
                stop.check()
                val (check, layer) = work[i]
                val before = pieces(check, layer, older).around(older.itemsOn(layer))
                val left = before.flatMap { it.items }.mapNotNull { scope.view[it.key] }
                TouchedPieces(check, layer, before, pieces(check, layer, scope).around(left + scope.itemsOn(layer)))
            }
        }

        private fun ofBoard(wanted: List<Int>): List<Found> {
            val checks = wanted.filter { ALL[it] is BoardWideCheck }
            work = work.copy(wholeBoards = checks.size)
            stages.begin(BOARD, checks.size)
            return mapInParallel(checks.size, { Desk(scope, null) }) { desk, i ->
                stop.check()
                val before = desk.found.size
                desk.start(checks[i])
                (ALL[checks[i]] as BoardWideCheck).check(desk)
                stages.step()
                desk.found.subList(before, desk.found.size).toList()
            }.flatten()
        }

        fun changed(older: CheckScope, found: List<Found>): List<Found> {
            prepare()
            val states = scope.changed
            val handles = states.mapTo(HashSet()) { it.key.handle }
            for (state in states) for (view in listOf(older, scope)) view.addDependent(state, handles)
            val joined = HashSet(handles).also { all -> repeat(HOPS) { all.addAll(neighbours(older, all) + neighbours(scope, all)) } }
            val whole = needed.filter { isAskingFarther(ALL[it], states) || ALL[it].isOutdated(scope, older) }.toSet()
            val redone = HashMap<Int, Set<Int>>()
            for (i in needed) {
                val check = ALL[i] as? ItemCheck ?: continue
                if (i !in whole) redone[i] = watchers(check, states, if (check.readsJoints) joined else handles)
            }
            val nets = HashSet<Int>()
            scope.connectivity.forEachChangedNet(older.connectivity) { nets += it }
            val wide = needed.filter { i ->
                i in whole ||
                    (ALL[i] as? BoardWideCheck)?.let { check -> states.any(check::isTouchedBy) } == true
            }
            val (all, some) = needed.filter { ALL[it] is CopperCheck }.partition { it in whole }
            val pieces = touchedPieces(some, older, handles)
            val gone = pieces.associate { (it.check to it.layer) to it.keys }
            val kept = found.filter { it.isKept(redone, nets, wide, whole, gone) }
            return kept + ofItems(work(redone, whole), redone) + ofNets(nets.sorted()) +
                ofPieces { ofCopper(all) + pieces.flatMap { touched -> touched.after.map { touched.check to it } } } + ofBoard(wide)
        }

        private fun Found.isKept(
            redone: Map<Int, Set<Int>>,
            nets: Set<Int>,
            wide: List<Int>,
            whole: Set<Int>,
            gone: Map<Pair<Int, Layer>, Set<ItemKey>>,
        ): Boolean = when {
            check in whole || check !in needed -> false
            // What a check of joints finds belongs to the item it started from, and that is redone where anything near by the joints changes.
            (ALL[check] as? ItemCheck)?.readsJoints == true -> first !in redone.getValue(check)
            ALL[check] is ItemCheck -> redone.getValue(check).let { first !in it && second !in it }
            ALL[check] is NetCheck -> net !in nets
            ALL[check] is CopperCheck -> piece !in gone.getValue(check to layer)
            else -> check !in wide
        }

        /** Whether rules ask about more than the items at hand, so that a change of one can matter for any other. */
        private fun isAskingFarther(check: Check, states: List<PlacedItem>): Boolean =
            check !is BoardWideCheck && check.kinds.any { scope.book.canChangeOthers(it, states) }

        /** The [handles] that were changed, and those that [check] watches near the [states] they had and have. */
        private fun watchers(check: ItemCheck, states: List<PlacedItem>, handles: Set<Int>): Set<Int> {
            if (check !is WatchfulCheck) return handles
            val all = HashSet(handles)
            val add = { item: PlacedItem -> if (check.watches(item)) all += item.key.handle }
            val reach = check.reach(scope)
            // Footprints come before their parts, most of which are in a box that was looked at for the whole.
            val seen = HashMap<Layer, ArrayList<Box>>()
            for (state in states) {
                val near = state.box.inflated(reach)
                for (layer in check.layersTouched(state, scope)) {
                    val boxes = seen.getOrPut(layer) { ArrayList() }
                    if (boxes.any { near in it }) continue
                    boxes += near
                    scope.view.forEach(layer, near, add)
                    scope.view.forEachFootprint(layer, near, add)
                }
                if (state.hole != null) scope.view.forEachDrilled(near, add)
            }
            return all
        }

        private fun work(redone: Map<Int, Set<Int>>, whole: Set<Int>): List<Pair<PlacedItem, IntArray>> {
            val checksOf = HashMap<Int, ArrayList<Int>>()
            for ((check, handles) in redone) for (handle in handles) checksOf.getOrPut(handle) { ArrayList() } += check
            val everywhere = whole.filter { ALL[it] is ItemCheck }
            val handles = if (everywhere.isEmpty()) {
                checksOf.keys.sorted()
            } else {
                ArrayList<Int>().also { list -> scope.view.forEach { if (it.key.isWhole) list += it.key.handle } }
            }
            val work = ArrayList<Pair<PlacedItem, IntArray>>()
            for (handle in handles) {
                val item = scope.view[ItemKey(handle)] ?: continue
                val checks = (checksOf[handle].orEmpty() + everywhere).sorted().toIntArray()
                work += item to checks
                if (item is FootprintItem) item.parts.mapTo(work) { it to checks }
            }
            return work
        }

        /** Adds what depends on [state], as what it touches can have a ring, or a net, for being touched. */
        private fun CheckScope.addDependent(state: PlacedItem, handles: MutableSet<Int>) {
            for (layer in state.layers and copper) {
                view.forEach(layer, state.box) { item ->
                    val isDependent = item.stack?.let { it.unusedRings != UnusedRings.KEEP } == true ||
                        (item is PadItem && item.isFree(facts)) || ((item as? DrawnItem)?.form as? TextForm)?.isKnockout == true
                    if (isDependent) handles += item.key.handle
                }
            }
        }

        private fun neighbours(scope: CheckScope, handles: Set<Int>): Set<Int> {
            val all = HashSet<Int>()
            for (handle in handles) {
                for (node: Node in scope.connectivity.nodesOfItem(handle)) {
                    scope.connectivity.neighbours(node).forEach { all += it.key.handle }
                }
            }
            return all
        }
    }

    /** What a change touched on one layer: the pieces there were [before] it, and those there are [after] it. */
    private class TouchedPieces(val check: Int, val layer: Layer, before: List<CopperPiece>, val after: List<CopperPiece>) {
        /** The names of all pieces that are not what they were. */
        val keys: Set<ItemKey> = (before + after).flatMap { piece -> piece.items.map { it.key } }.toSet()
    }

    /** A desk for each check, since each is redone for other items. */
    private class DeskSet(scope: CheckScope, private val redone: Map<Int, Set<Int>>?) {
        private val whole = Desk(scope, null)
        private val desks = redone?.mapValues { Desk(scope, it.value) }.orEmpty()

        fun check(check: Int, item: PlacedItem) {
            val desk = desks[check] ?: whole
            desk.start(check, item)
            (ALL[check] as ItemCheck).check(item, desk)
        }

        /** What [work] finds. */
        fun take(work: () -> Unit): List<Found> {
            work()
            val found = whole.found + desks.keys.sorted().flatMap { desks.getValue(it).found }
            whole.found.clear()
            desks.values.forEach { it.found.clear() }
            return found
        }
    }

    companion object {
        private const val CHUNK = 16

        /** How far what is joined to an item can be, for a check that asks for it. */
        private const val HOPS = 2

        // The stages of a check, and how long they take next to each other.
        private const val PREPARING = 0
        private const val ITEMS = 1
        private const val NETS = 2
        private const val LOOKING_FOR_COPPER = 3
        private const val COPPER = 4
        private const val BOARD = 5
        private val WEIGHTS = listOf(2, 9, 1, 2, 5, 1)
        private val STAGES =
            listOf(CheckStage.CONNECTIONS, CheckStage.ITEMS, CheckStage.NETS, CheckStage.COPPER, CheckStage.COPPER, CheckStage.BOARD)

        /** What a check of the whole board looks at when its progress is [done], from 0 to 1. */
        fun stageAt(done: Double): CheckStage {
            val stage = WEIGHTS.runningReduce(Int::plus).indexOfFirst { done * WEIGHTS.sum() < it }
            return STAGES.getOrElse(stage) { CheckStage.BOARD }
        }

        private val ALL: List<Check> = listOf(
            CopperClearanceCheck,
            HoleCheck,
            PhysicalClearanceCheck,
            EdgeCheck,
            OutlineCheck,
            CourtyardCheck,
            BanCheck,
            SilkCheck,
            SilkOnMaskCheck,
            MaskBridgeCheck,
            MaskApertureCheck,
            HoleSizeCheck,
            TrackSizeCheck,
            ViaSizeCheck,
            RingCheck,
            LineWidthCheck,
            TextCheck,
            DanglingCheck,
            TrackEndCheck,
            NetJointsCheck,
            TrackAngleCheck,
            ThermalCheck,
            SliverCheck,
            ConnectionWidthCheck,
            FootprintCheck,
            NetTieCheck,
            PadCheck,
            DisabledLayerCheck,
            AssertionCheck,
            TextVariableCheck,
            FrameTextCheck,
            NetClassCheck,
            BoardOutlineCheck,
            BoreCheck,
            MicroviaStackCheck,
            GeneratorCheck,
            LengthCheck,
            CreepageCheck, PairCheck, LibraryCheck,
            ReturnPathCheck,
            ChainProfileCheck,
        )

        private val ORDER = compareBy<Violation>(
            { it.check },
            { it.at },
            { it.layer.id },
        ).then { a, b -> compareLists(a.items, b.items) }.thenBy { it.text }

        private fun <T : Comparable<T>> compareLists(a: List<T>, b: List<T>): Int {
            for (i in 0 until minOf(a.size, b.size)) a[i].compareTo(b[i]).let { if (it != 0) return it }
            return a.size.compareTo(b.size)
        }

        /**
         * The report that [text] was made of by [toText], for a [book] with the same board and rules in this program. What it knew of the
         * board beside the faults is worked out again when it is needed.
         */
        fun read(book: RuleBook, text: String, surroundings: BoardSurroundings = BoardSurroundings()): BoardReport {
            val (found, work) = ReportText(book).read(text)
            return BoardReport(CheckScope(book, surroundings), found, work)
        }

        /** Checks the whole board of [book]. The zones are taken as they are filled. */
        fun of(
            book: RuleBook,
            surroundings: BoardSurroundings = BoardSurroundings(),
            stop: StopSign = StopSign.NEVER,
            progress: Progress = Progress.NONE,
        ): BoardReport {
            val scope = CheckScope(book, surroundings)
            val stages = Stages(progress, WEIGHTS)
            val run = Run(scope, stop, stages)
            return BoardReport(scope, run.all(), run.work).also { stages.end() }
        }
    }
}

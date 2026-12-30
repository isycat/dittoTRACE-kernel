package dittotrace.autorouting

import dittotrace.board.Generator
import dittotrace.board.ItemKey
import dittotrace.board.Track
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.ZoneStyle
import dittotrace.board.checks.BoardReport
import dittotrace.board.checks.LimitedRoute
import dittotrace.board.checks.Violation
import dittotrace.board.checks.limitedRoutes
import dittotrace.board.checks.netsWithLengths
import dittotrace.board.connectivity.Cluster
import dittotrace.board.connectivity.Gap
import dittotrace.board.connectivity.NetWiring
import dittotrace.board.connectivity.Node
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.zones.ChangedPlace
import dittotrace.board.zones.ZoneFiller
import dittotrace.board.zones.ZonePatches
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Severity
import dittotrace.model.Uuid
import dittotrace.model.copperStack
import dittotrace.work.Room
import kotlin.math.abs

/** What the work is about: the nets that are routed, and what of the board it may take up again. */
internal class Scope(book: RuleBook, val options: AutoRouteOptions) {
    /** The rules with none of those checked that routes have no part in. */
    val book: RuleBook = RuleBook(
        book.facts,
        book.settings.copy(
            severities = BoardCheck.entries.associateWith { if (it in WATCHED) book.settings.severity(it) else Severity.IGNORED },
        ),
        book.userRules,
    )

    /** Whether pieces of zones that join nothing count as wrong on this board. */
    val mindsIslands: Boolean = book.settings.severity(BoardCheck.ISOLATED_COPPER) != Severity.IGNORED

    /** Whether these are errors, and worth many vias and more tracks. */
    val forbidsIslands: Boolean = book.settings.severity(BoardCheck.ISOLATED_COPPER) == Severity.ERROR
    private val board = book.facts.board
    val nets: List<Int> = board.nets.table.handles.toList().filter { it > 0 && options.nets?.contains(it) != false }
    private val chosen = nets.toHashSet()
    private val firstReport = BoardReport.of(this.book)
    private val known = firstReport.violations.mapTo(HashSet(), ::keyOf)
    private val fixed: Set<Uuid> = HashSet<Uuid>().also { fixed ->
        if (options.movesOld) board.all<Generator>().forEach { fixed += it.members }
    }

    /** Several ways are tried at once for what is still open. On fine lattices of large areas all of them would take gigabytes together. */
    val room = Room(MOST_PLACES)

    /** The tracks and vias that are not to be laid anew, as their nets are as long as they are to be. */
    var kept: Set<Uuid> = emptySet()

    /** Those that are only pushed out where there is no other way. */
    var favoured: Set<Uuid> = emptySet()
        private set

    /** Has [items] stay where they are if they are to be [isKept], or go elsewhere only where there is no other way. */
    fun favour(items: Set<Uuid>, isKept: Boolean) {
        favoured = items
        kept = if (isKept) items else emptySet()
    }

    /** What is joined to nothing and can never be, by the items that are part of it, with the reason for each. Nothing is tried for it. */
    var shut: Map<ItemKey, OpenJoint.Reason> = emptyMap()

    /** Whether there is so much to route that dear vias would take far too long. */
    val isLarge: Boolean get() = joints > LARGE

    /** Whether there is so much that vias are to be cheaper than on small boards, as ways are looked for longer the dearer they are. */
    val isMiddling: Boolean get() = joints > MIDDLING

    /** How many joints there are to route. */
    private val joints: Int by lazy { book.facts.connectivity.value.let { all -> nets.sumOf { all.wiring(it).gaps.size } } }

    /** The gaps of [wiring] that there may be a way for. What can never be joined is left out, and the pieces around it are joined past it. */
    fun gapsOf(wiring: NetWiring): List<Gap> {
        val area = options.area
        val gaps = if (area == null) wiring.gaps else wiring.gaps.filter { it.from.at in area && it.to.at in area }
        if (gaps.isEmpty()) return gaps
        val closed = if (shut.isEmpty()) emptyList() else wiring.clusters.filter { whyShut(it) != null }
        val left = closed.fold(gaps) { all, cluster ->
            val nodes = cluster.nodes.toSet()
            val (here, others) = all.partition { it.from.node in nodes || it.to.node in nodes }
            others + here.map { if (it.from.node in nodes) it.to else it.from }.zipWithNext(::Gap)
        }
        return sides?.gapsWithin(wiring, left) ?: left
    }

    /** Which pieces of nets are out of each other's reach as there can be no vias, or null where there can be some. */
    val sides: Sides? by lazy {
        var hasOwn = false
        book.facts.view.forEach { if (it is ViaItem && isOurs(it)) hasOwn = true }
        if (options.mostVias == 0 && !hasOwn) Sides(book, options.layers) else null
    }

    /** Why [cluster] can never be joined to anything, or null where that is not known. */
    fun whyShut(cluster: Cluster): OpenJoint.Reason? =
        if (shut.isEmpty()) null else cluster.nodes.firstNotNullOfOrNull { node -> shut[node.key].takeIf { node !is Node.Island } }

    /** All nets whose lengths rules limit, whether they are routed here or not. */
    val withLengths: Set<Int> by lazy { this.book.netsWithLengths() }

    /** The least area that all pads of the board are in. */
    val extent: Box = ArrayList<Box>().also { all ->
        book.facts.view.forEach { if (it is PadItem) all += it.box }
    }.fold(Box.EMPTY, Box::merged)

    /** The inner layers that zones cover most of. */
    val planes: LayerSet = planesOf(book)

    private fun planesOf(book: RuleBook): LayerSet {
        val zones = book.facts.zones.filter { it.parent == null && it.item.rule == null && it.outline.isNotEmpty() }
        val layers = board.layers.enabled.copperStack()
        val half = zones.fold(Box.EMPTY) { box, zone -> box.merged(zone.box) }.area / 2
        val covered = layers.drop(1).dropLast(1).filter { layer -> zones.filter { layer in it.layers }.sumOf { it.outline.area } > half }
        return LayerSet.of(covered)
    }

    fun first(): Standing = Standing(this, book, firstReport)

    /** How the pieces of zones that join nothing are treated. While routes are laid all are kept, as they may be joined later. */
    private val islands: Map<Int, ZoneStyle.Islands> = buildMap {
        for (zone in book.facts.zones) if (zone.parent == null && zone.item.rule == null) put(zone.key.handle, zone.item.style.islands)
    }

    fun withAllPieces(book: RuleBook): RuleBook = withIslands(book) { ZoneStyle.Islands.KEEP }

    /** [book] with its zones as they were asked for. They have to be filled anew after that. */
    fun asAsked(book: RuleBook): RuleBook = withIslands(book) { islands.getValue(it) }

    private fun withIslands(book: RuleBook, style: (Int) -> ZoneStyle.Islands): RuleBook = if (islands.isEmpty()) {
        book
    } else {
        book.after(
            book.facts.board.edited {
                for (handle in islands.keys) {
                    val zone = book.facts.board.items[handle] as Zone
                    set(handle, zone.copy(style = zone.style.copy(islands = style(handle))))
                }
            },
        )
    }

    fun has(net: Int): Boolean = net in chosen

    /** Whether [item] may be taken out again, or could be if it was not kept where [isKept]. */
    fun isOurs(item: PlacedItem, isKept: Boolean = false): Boolean = when {
        !isKept && item.item.id in kept -> false
        item !is TrackItem && item !is ViaItem -> false
        item.item.id !in board.handles -> true
        else -> options.movesOld && item.net in chosen && !item.item.isLocked && item.item.id !in fixed
    }

    /** What is wrong with a board that was not wrong with the first one. */
    fun newFaults(report: BoardReport): List<Violation> = report.violations.filter { it.exclusion == null && keyOf(it) !in known }

    private fun keyOf(fault: Violation): Any = fault.check to fault.ids.toSet()

    val oldVias: Int = board.all<Via>().size

    /** How many vias there may be on the whole board. */
    val mostVias: Int = options.mostVias?.let { oldVias + it } ?: Int.MAX_VALUE

    /** What it takes to route [nets] in [area], or all over where that is empty. */
    fun task(
        nets: Collection<Int> = this.nets,
        area: Box = options.area ?: Box.EMPTY,
        fineness: Int = Effort.USUAL_FINENESS,
        care: Int = 1,
    ): Task = Task(this, nets, area, Effort(fineness, care))

    companion object {
        /** The most places that a lattice may have, for all layers and sizes, and all lattices that are worked on at the same time. */
        const val MOST_PLACES = 60_000_000L

        /** So many joints are very many. */
        private const val LARGE = 2_500
        private const val MIDDLING = 500

        /** What can only be set right by making whole nets longer or shorter. */
        private val LENGTHS = setOf(
            BoardCheck.LENGTH,
            BoardCheck.SKEW,
            BoardCheck.PAIR_UNCOUPLED,
            BoardCheck.PAIR_GAP,
            BoardCheck.STUB_LENGTH,
            BoardCheck.VIA_COUNT,
        )

        /** What routes can break and other routes can mend. */
        private val MENDABLE = setOf(
            BoardCheck.SHORT, BoardCheck.NOT_ALLOWED, BoardCheck.CLEARANCE, BoardCheck.CREEPAGE, BoardCheck.TRACKS_CROSSING,
            BoardCheck.EDGE_CLEARANCE, BoardCheck.COPPER_OUTSIDE_BOARD, BoardCheck.STARVED_THERMAL, BoardCheck.HOLE_CLEARANCE,
            BoardCheck.HOLE_TO_HOLE, BoardCheck.HOLES_AT_ONE_PLACE, BoardCheck.CONNECTION_WIDTH, BoardCheck.TRACK_WIDTH,
            BoardCheck.TRACK_ANGLE, BoardCheck.TRACK_SEGMENT_LENGTH, BoardCheck.ANNULAR_WIDTH, BoardCheck.HOLE_SIZE,
            BoardCheck.VIA_DIAMETER, BoardCheck.HOLE_ASPECT_RATIO, BoardCheck.ASSERTION_FAILURE, BoardCheck.GENERIC_WARNING,
            BoardCheck.GENERIC_ERROR, BoardCheck.MASK_BRIDGE,
        )

        /** What is wrong in the end is told, but mended by other means, where it can be. */
        private val LEFT_OVER = setOf(BoardCheck.ISOLATED_COPPER, BoardCheck.DANGLING_TRACK, BoardCheck.DANGLING_VIA)
        private val WATCHED = MENDABLE + LENGTHS + LEFT_OVER

        val Violation.isMendable: Boolean get() = check in MENDABLE
    }
}

/** A state of the board under work: what is still missing there, and what is wrong with it. */
internal class Standing(
    private val scope: Scope,
    val book: RuleBook,
    private val report: BoardReport,
    /** Whether zones have to be filled as a whole next, as they are to be filled in another way than they are. */
    private val isStale: Boolean = false,
) {
    /** What is open and may be joined still. */
    val gaps: List<Gap> = book.facts.connectivity.value.let { all -> scope.nets.flatMap { scope.gapsOf(all.wiring(it)) } }

    /** All that is open, also what can never be joined. */
    val allGaps: List<Gap> get() = book.facts.connectivity.value.let { all -> scope.nets.flatMap { all.wiring(it).gaps } }

    /** All that is wrong because of the work. */
    val allFaults: List<Violation> = scope.newFaults(report)
    val faults: List<Violation> = allFaults.filter { with(Scope) { it.isMendable } }

    /** The pads that too few spokes join to a zone, with the layer of it. */
    val starved: Map<ItemKey, Layer> = buildMap {
        for (fault in faults) {
            if (fault.check == BoardCheck.STARVED_THERMAL) {
                for (key in fault.items) {
                    if (book.facts.view[key] is PadItem) put(key, fault.layer)
                }
            }
        }
    }

    /** What rules limit the length of. */
    val limitedRoutes: List<LimitedRoute> by lazy { report.limitedRoutes().filter { scope.has(it.net) } }

    /** How many routes are too short or too long. */
    val misses: Int by lazy { limitedRoutes.count { it.isTooShort || it.isTooLong } }

    /** The fewer the better. */
    val score: Int get() = gaps.size + faults.size

    /** How many of the faults are more than warnings. */
    val errors: Int = faults.count { it.severity == Severity.ERROR }

    /** Whether all is joined, and no rule broken that other routes can keep. */
    val isSound: Boolean get() = gaps.isEmpty() && errors == 0
    val vias: Int get() = book.facts.board.all<Via>().size - scope.oldVias

    /** The standing with the board of [later], where the zones that its new items are in are filled again, or all if [isWhole]. */
    fun after(later: RuleBook, isWhole: Boolean = false): Standing {
        val filled = refilled(later, isWhole || isStale)
        return Standing(scope, filled, report.after(filled))
    }

    /** The standing with [other], which has the same copper, but zones that are to be filled in another way. */
    fun with(other: RuleBook): Standing = Standing(scope, other, report, isStale = isStale || other !== book)

    private fun refilled(later: RuleBook, isWhole: Boolean): RuleBook {
        if (later.facts.zones.none { it.item.rule == null }) return later
        val changed = ArrayList<ChangedPlace>()
        later.facts.board.items.changesSince(book.facts.board.items) { handle, before, after ->
            val key = ItemKey(handle)
            if (before is Track || before is Via) book.facts.view[key]?.let { changed += placesOf(it) }
            if (after is Track || after is Via) later.facts.view[key]?.let { changed += placesOf(it) }
        }
        val patched = if (isWhole) null else ZonePatches(later).fill(changed)
        if (patched != null) return later.after(patched)
        val fill = ZoneFiller(later).fill { zone -> isWhole || changed.any { it.box.inflated(NEAR).intersects(zone.box) } }
        return later.after(fill.board)
    }

    /** Where [item] is, a long track bit by bit, as the box of a slanted one is mostly empty. */
    private fun placesOf(item: PlacedItem): List<ChangedPlace> {
        val track = item.item as? TrackSegment ?: return listOf(ChangedPlace(item.box, item.layers))
        val way = track.end - track.start
        val count = maxOf(1, maxOf(abs(way.x), abs(way.y)) / BIT)
        fun at(i: Int) = track.start + Point((way.x.toLong() * i / count).toInt(), (way.y.toLong() * i / count).toInt())
        return List(count) { i -> ChangedPlace(Box.ofCorners(at(i), at(i + 1)).inflated(track.width / 2), item.layers) }
    }

    private companion object {
        /** A track farther than this from a zone does not change its fill. */
        const val NEAR = 1_000_000

        /** How long the bits of tracks are, in nanometres. */
        const val BIT = 1_000_000
    }
}

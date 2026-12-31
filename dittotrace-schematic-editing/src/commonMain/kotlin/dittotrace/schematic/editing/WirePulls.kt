package dittotrace.schematic.editing

import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.squaredDistanceTo
import dittotrace.schematic.BusEntry
import dittotrace.schematic.Junction
import dittotrace.schematic.Label
import dittotrace.schematic.Line
import dittotrace.schematic.NoConnect
import dittotrace.schematic.PinDirection
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Symbol
import dittotrace.schematic.connectionPoints
import dittotrace.schematic.isWired
import dittotrace.schematic.moved
import dittotrace.schematic.pinsOf
import dittotrace.schematic.placed
import kotlin.math.abs
import kotlin.math.sign

/** What wires do when that they are connected to moves away. */
enum class WirePull {
    /** They stay where they are. */
    NONE,

    /** Their ends go along, whatever way they lie then. */
    STRAIGHT,

    /** Their ends go along, and those that lie or stand go on doing so: corners move, and new ones are made. */
    SQUARE,
}

/** What moves at the point [at]: the item of [mover], or a part of it. */
internal class Tug(val mover: Int, val at: Point, val by: Point)

private val Line.isLevel get() = start.y == end.y
private val Line.isUpright get() = start.x == end.x
private val Line.isSquare get() = isLevel || isUpright

/** The part of the offset along what is level, or along what is upright. */
private fun Point.along(isLevel: Boolean) = if (isLevel) Point(x, 0) else Point(0, y)

private fun Point.across(isLevel: Boolean) = along(!isLevel)

private fun Point.coordinate(isLevel: Boolean) = if (isLevel) x else y

private operator fun List<Point>.contains(p: Point): Boolean = zipWithNext().any { (a, b) -> Segment(a, b).nearestPoint(p) == p }

private fun List<Point>.nearest(p: Point): Point =
    zipWithNext { a, b -> Segment(a, b).nearestPoint(p) }.minByOrNull { it.squaredDistanceTo(p) } ?: single()

/**
 * Works out where wires go when the items in [moved] move by what is given there, and the points of [tugs] too. The sheet
 * itself changes in [apply].
 */
internal class WirePuller(
    private val draft: SheetDraft,
    moved: Map<Int, Point>,
    private val tugs: List<Tug>,
    private val isSquare: Boolean,
    private val pitch: Int,
) {
    private val file = draft.file

    /** All that moves as a whole, by how much. */
    private val carried = LinkedHashMap(moved)
    private val waiting = ArrayDeque<Tug>()

    /** Points that whatever is there leaves, with how far it goes. */
    private val shifts = HashMap<Point, Point>()

    /** Corners that make room for a wire, with how far they go. */
    private val corners = HashMap<Point, Point>()

    /** Points at which something stays, with how far it slides. */
    private val held = HashMap<Point, Point>()

    /** Ends of lines that are pulled off what stays at their point. */
    private val loose = HashMap<Int, Tug>()
    private val pulled = LinkedHashSet<Int>()
    private val stubs = ArrayList<Route>()
    private val bends = LinkedHashMap<Int, Route>()

    /** What was moved or changed. */
    val touched = LinkedHashSet<Int>()

    /**
     * A way from [from], which stays, to [to]. A wire went there from it to [corner] before, which is [from] where there was
     * none. The way begins and ends along one axis and crosses over at [turn].
     */
    private inner class Route(
        val from: Point,
        val corner: Point,
        val to: Point,
        val isLevel: Boolean,
        val like: Line,
        val turnsAtOnce: Boolean,
    ) {
        val across = (to - corner).across(isLevel)
        private val base = if (corner == from) to else corner
        val direction = (base - from).coordinate(isLevel).sign
        var rank = 0

        /** The points of the way. */
        fun path(): List<Point> {
            if (!isSquare) return listOf(from, to)
            val start = from.coordinate(isLevel)
            val end = to.coordinate(isLevel)
            val turn = if (turnsAtOnce) {
                start
            } else {
                (
                    base.coordinate(
                        isLevel,
                    ) - rank * pitch * direction
                    ).coerceIn(minOf(start, end), maxOf(start, end))
            }
            val bend = if (isLevel) Point(turn, from.y) else Point(from.x, turn)
            return listOf(from, bend, bend + (to - from).across(isLevel), to).distinct()
        }
    }

    init {
        for ((handle, by) in moved) follow(handle, by)
        waiting += tugs
        pull()
    }

    private fun follow(handle: Int, by: Point) {
        for (p in file.connectionPoints(draft[handle]).distinct()) waiting += Tug(handle, p, by)
    }

    /** Goes over all points that move, and again where entries of a bus move with it. */
    private fun pull() {
        while (true) {
            while (waiting.isNotEmpty()) release(waiting.removeFirst())
            for (handle in pulled.toList()) bend(handle)
            rank()
            val more = pulled.toList().flatMap(::entriesToMove)
            if (more.isEmpty()) return
            for ((handle, by, other) in more) if (carried.put(handle, by) == null) waiting += Tug(handle, other, by)
            corners.clear()
            bends.clear()
        }
    }

    private fun carry(handle: Int, by: Point) {
        if (handle in carried) return
        carried[handle] = by
        follow(handle, by)
    }

    private fun release(tug: Tug) {
        val p = tug.at
        val mover = draft[tug.mover]
        if (mover is Line && mover.isWired && tug.mover in carried) carryWhatIsOn(mover, tug.by)
        if (p in shifts || p in held) return
        val here = draft.connectedAt(p).filter { it !in carried && it != tug.mover }
        val items = here.associateWith { draft[it] }
        for ((handle, item) in items) if (item is NoConnect) carry(handle, tug.by)
        val others = items.filterValues { it !is NoConnect }
        if (others.values.all { it is Junction }) releaseAlone(tug, mover, others.keys) else releaseFrom(tug, mover, others)
    }

    /** Moves on from a point where there are at most [dots] beside the mover. */
    private fun releaseAlone(tug: Tug, mover: SchematicItem, dots: Collection<Int>) {
        if (mover is Line && tug.mover !in carried) {
            shifts[tug.at] = tug.by
            pulled += tug.mover
        }
        for (handle in dots) carry(handle, tug.by)
        if (mover is Label || mover is BusEntry) leave(tug, mover)
    }

    /** Whether what is at a point keeps it where it is. */
    private fun isHolding(mover: SchematicItem, others: Collection<SchematicItem>): Boolean =
        others.any { it !is Line && it !is Label } || (mover !is Line && others.none { it is Line })

    private fun releaseFrom(tug: Tug, mover: SchematicItem, others: Map<Int, SchematicItem>) {
        val p = tug.at
        val lines = others.filterValues { it is Line }
        val entry = others.entries.singleOrNull()?.takeIf { it.value is BusEntry && mover is Line }
        val slide = entry?.let { slide(it.value as BusEntry, p, tug.by) } ?: Point.ZERO
        if (entry != null && slide != Point.ZERO) carry(entry.key, slide)
        val stays = isHolding(mover, others.values)
        val isEnd = mover is Line && tug.mover !in carried
        if (isEnd) pulled += tug.mover
        when {
            stays && isEnd -> loose[tug.mover] = tug
            stays -> {
                held[p] = slide
                stub(tug, slide, others.values, mover)
            }
            lines.isEmpty() && !isEnd -> for (handle in others.keys) carry(handle, tug.by)
            else -> {
                shifts[p] = tug.by
                pulled += lines.keys
            }
        }
    }

    /** Labels and bus entries on a line go where it goes. */
    private fun carryWhatIsOn(line: Line, by: Point) {
        for (handle in draft.near(line.box)) {
            if (handle in carried) continue
            val item = draft[handle]
            if (item is Label && item.at in line) carried[handle] = by
            if (item is BusEntry && line.kind == Line.Kind.BUS && file.connectionPoints(item).any { it in line }) carry(handle, by)
        }
    }

    /** How far an entry whose end at [p] is pulled goes along its bus. */
    private fun slide(entry: BusEntry, p: Point, by: Point): Point {
        val onBus = if (entry.at == p) entry.end else entry.at
        return draft.linesNear(onBus.box()).map { draft[it] as Line }.filter { it.kind == Line.Kind.BUS && it.isSquare && onBus in it }
            .map { by.along(it.isLevel) to it }.firstOrNull { (along, bus) -> onBus + along in bus }?.first ?: Point.ZERO
    }

    /** A label or a bus entry leaves a line that it was on, not at an end of it. */
    private fun leave(tug: Tug, mover: SchematicItem) {
        val line = draft.linesNear(tug.at.box()).filter { it !in carried }.map { draft[it] as Line }.find { tug.at in it } ?: return
        if (tug.at + tug.by in line) return
        held[tug.at] = Point.ZERO
        stub(tug, Point.ZERO, listOf(line), mover)
    }

    /** A new wire between what stays at a point, or slides by [slide], and what goes. */
    private fun stub(tug: Tug, slide: Point, others: Collection<SchematicItem>, mover: SchematicItem) {
        val from = tug.at + slide
        val to = tug.at + if (mover is Line) fitted(mover, tug.by) else tug.by
        if (from == to) return
        val line = (listOf(mover) + others).firstNotNullOfOrNull { it as? Line }
        val isBus = (listOf(mover) + others).any { it is Label && isBusName(it.text) }
        val like = line ?: Line(tug.mover.let { draft[it].id }, if (isBus) Line.Kind.BUS else Line.Kind.WIRE, from, to)
        val isLevel = if (mover is Line &&
            mover.isSquare
        ) {
            !mover.isLevel
        } else {
            (others + mover).firstNotNullOfOrNull { liesPin(it, tug.at) } ?: (line?.isLevel != true)
        }
        stubs += Route(from, from, to, isLevel, like, turnsAtOnce = false)
    }

    /** Whether the pin that [item] has at [p] lies, null where it has none there. */
    private fun liesPin(item: SchematicItem, p: Point): Boolean? {
        val pin = (item as? Symbol)?.let { symbol -> file.pinsOf(symbol).find { symbol.placed(it.at) == p } } ?: return null
        return (pin.direction == PinDirection.LEFT || pin.direction == PinDirection.RIGHT) != item.orientation.isSideways
    }

    /** How far an end that something holds goes with its line: a square line is not made longer or shorter. */
    private fun fitted(line: Line, by: Point): Point = if (isSquare && line.isSquare) by.across(line.isLevel) else by

    /** Makes room for the line of [handle] where one end of it was pulled away across it. */
    private fun bend(handle: Int) {
        val line = draft[handle] as Line
        if (!isSquare || !line.isSquare || line.start == line.end) return
        val startShift = shift(handle, line.start)
        val endShift = shift(handle, line.end)
        when {
            startShift != null && endShift != null -> Unit
            startShift != null -> bend(handle, from = line.end, corner = line.start, startShift)
            endShift != null -> bend(handle, from = line.start, corner = line.end, endShift)
        }
    }

    private fun bend(handle: Int, from: Point, corner: Point, by: Point) {
        val line = draft[handle] as Line
        val across = by.across(line.isLevel)
        if (across == Point.ZERO) return
        val others = draft.connectedAt(from).filter { it != handle && draft[it] !is Label }.map { it to draft[it] }
        val isPassed = draft.linesNear(from.box()).any { from in draft[it] as Line && !(draft[it] as Line).hasEnd(from) }
        val next = others.singleOrNull()?.takeIf { (_, other) -> other is Line && other.isSquare && other.isLevel != line.isLevel }
        if (!isPassed && (others.isEmpty() || next != null)) {
            corners[from] = (corners[from] ?: Point.ZERO) + across
            if (next != null) pulled += next.first
        } else {
            val turnsAtOnce = others.all { (_, other) -> other is Line || other is Junction }
            bends[handle] = Route(from, corner, corner + by, line.isLevel, line, turnsAtOnce)
        }
    }

    /** How far the end at [p] of the line of [handle] is pulled. */
    private fun shift(handle: Int, p: Point): Point? = loose[handle]?.takeIf { it.at == p }?.by ?: shifts[p]

    private fun goal(handle: Int, p: Point): Point = p + (shift(handle, p) ?: corners[p] ?: Point.ZERO)

    /** The line of [handle] after all, from its start to its end. */
    private fun path(handle: Int): List<Point> {
        val line = draft[handle] as Line
        val route = bends[handle] ?: return listOf(goal(handle, line.start), goal(handle, line.end))
        return if (route.from == line.start) route.path() else route.path().asReversed()
    }

    /** Where what was on [line] at [p] is once it goes along [path]. */
    private fun follow(handle: Int, line: Line, path: List<Point>, p: Point): Point {
        if (line.hasEnd(p)) return if (p in shifts || p !in held) goal(handle, p) else p
        val moves = listOf(line.start, line.end).map { goal(handle, it) - it }
        val aside = moves.map { it.across(line.isLevel) }.distinct().singleOrNull()
        val choices = if (aside != null) listOf(p + aside) else listOf(p) + moves.flatMap { listOf(p + it.across(line.isLevel), p + it) }
        return choices.find { it in path } ?: path.nearest(p)
    }

    private data class EntryMove(val handle: Int, val by: Point, val other: Point)

    /** The entries of a bus that would be left behind. */
    private fun entriesToMove(handle: Int): List<EntryMove> {
        val line = draft[handle] as Line
        if (line.kind != Line.Kind.BUS) return emptyList()
        val path = path(handle)
        return draft.near(line.box).filter { it !in carried }.mapNotNull { other ->
            val entry = draft[other] as? BusEntry ?: return@mapNotNull null
            val on = listOf(entry.at, entry.end).find { it in line } ?: return@mapNotNull null
            val by = follow(handle, line, path, on) - on
            if (by == Point.ZERO) null else EntryMove(other, by, if (on == entry.at) entry.end else entry.at)
        }
    }

    /** Wires side by side turn one after the other, so that they do not run over each other. */
    private fun rank() {
        for (group in (stubs + bends.values).groupBy { Triple(it.isLevel, it.direction, it.across) }.values) {
            val (isLevel, _, across) = group.first().let { Triple(it.isLevel, it.direction, it.across.coordinate(!it.isLevel)) }
            if (across == 0) continue
            val sorted = group.sortedBy { it.from.coordinate(!isLevel).toLong() * across.sign }
            sorted.first().rank = 0
            sorted.zipWithNext { last, next ->
                val distance = abs(next.from.coordinate(!isLevel).toLong() - last.from.coordinate(!isLevel))
                next.rank = if (distance <= abs(across.toLong())) last.rank + 1 else 0
            }
        }
    }

    fun apply() {
        val paths = pulled.associateWith(::path)
        val labels = labelsAlong(paths)
        val goals = carried.mapValues { (handle, by) ->
            draft[handle].let { if (it is Label) carriedLabel(it, by) else carriedItem(it, by) }
        }
        for ((handle, item) in goals) draft[handle] = item
        for ((handle, at) in labels) (draft[handle] as Label).let { draft[handle] = it.moved(at - it.at) }
        for ((handle, path) in paths) lay(handle, path)
        for (stub in stubs) {
            stub.path().zipWithNext { a, b -> touched += draft.add(stub.like.copy(id = draft.newId(), start = a, end = b)) }
        }
        touched += carried.keys + labels.keys
        for (p in shifts.keys + held.keys) draft.touch(p)
    }

    /** The labels on the lines that take new [paths], and where each goes. */
    private fun labelsAlong(paths: Map<Int, List<Point>>): Map<Int, Point> {
        val labels = LinkedHashMap<Int, Point>()
        for ((handle, path) in paths) {
            val line = draft[handle] as Line
            for (other in draft.near(line.box)) {
                val label = draft[other] as? Label ?: continue
                if (other !in carried && other !in labels && label.at in line) labels[other] = follow(handle, line, path, label.at)
            }
        }
        return labels
    }

    private fun carriedItem(item: SchematicItem, by: Point): SchematicItem =
        if (item is Line && item.isWired) item.copy(start = end(item, item.start, by), end = end(item, item.end, by)) else item.moved(by)

    private fun end(line: Line, p: Point, by: Point): Point = p + if (p in held) fitted(line, by) else by

    /** Where the label goes that moves with a line: as far as it does, but not past an end that something holds. */
    private fun carriedLabel(label: Label, by: Point): Label {
        val handle = draft.linesNear(label.at.box()).find { it in carried && label.at in draft[it] as Line }
        val line = handle?.let { draft[it] as Line }?.takeIf { it.start in held || it.end in held } ?: return label.moved(by) as Label
        val lineBy = carried.getValue(handle)
        val at = listOf(end(line, line.start, lineBy), end(line, line.end, lineBy)).nearest(label.at + by)
        return label.moved(at - label.at) as Label
    }

    /** Puts a line where [path] goes, with new ones for all but its first part. */
    private fun lay(handle: Int, path: List<Point>) {
        val line = draft[handle] as Line
        val points = if (path.size < 2) listOf(path.single(), path.single()) else path
        draft[handle] = line.copy(start = points[0], end = points[1])
        touched += handle
        points.drop(1).zipWithNext { a, b ->
            val part = line.copy(id = draft.newId(), start = a, end = b)
            touched += draft.add(part)
            draft.joinGroup(part.id, line.id)
        }
    }
}

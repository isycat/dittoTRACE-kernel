package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Generator
import dittotrace.board.ItemKey
import dittotrace.board.Track
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.connectivity.Node
import dittotrace.board.connectivity.looseEnd
import dittotrace.board.find
import dittotrace.board.shape
import dittotrace.drawing.covers
import dittotrace.geometry.Box
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Segment
import dittotrace.geometry.subtract

/** Which tracks and vias are taken away as being of no use. */
data class TrackCleaning(
    /** Tracks and vias that touch the copper of another net. */
    val shorts: Boolean = false,
    /** Vias on top of others or in pads that go through the board. */
    val vias: Boolean = false,
    /** Lines that go on from each other become one, and those without a length go. */
    val merges: Boolean = false,
    /** Tracks with an end that is joined to nothing. */
    val looseTracks: Boolean = false,
    val looseVias: Boolean = false,
    /** Tracks that are wholly inside a pad. */
    val tracksInPads: Boolean = false,
    /** The handles of the only items that may be taken away. Null where that is any. */
    val only: Set<Int>? = null,
)

/** Something that was cleaned: [items] are the handles that it was about, the first of them is gone or, for lines made one, stays. */
data class Cleaned(val kind: Kind, val items: List<Int>) {
    enum class Kind {
        SHORTING_TRACK,
        SHORTING_VIA,
        REDUNDANT_VIA,
        DUPLICATE_TRACK,
        POINT_TRACK,
        MERGED_TRACKS,
        LOOSE_TRACK,
        LOOSE_VIA,
        TRACK_IN_PAD,
        POINT_SHAPE,
        DUPLICATE_SHAPE,
        LINES_TO_RECTANGLE,
    }
}

/** The board of this connectivity after [cleaning], and what was done. Locked items and those of via stacks stay. */
fun Connectivity.cleaned(cleaning: TrackCleaning): Pair<Connectivity, List<Cleaned>> = TrackCleaner(this, cleaning).run()

private class TrackCleaner(private var joined: Connectivity, private val cleaning: TrackCleaning) {
    private val done = ArrayList<Cleaned>()
    private val inStacks: Set<Int> = joined.board.run {
        all<Generator>().filter { it.type == Generator.VIA_STACK }.flatMapTo(HashSet()) { it.members.mapNotNull(handles::get) }
    }
    private val board: Board get() = joined.board

    fun run(): Pair<Connectivity, List<Cleaned>> {
        if (cleaning.vias) removeTwinVias()
        if (cleaning.merges || cleaning.shorts) removePoints()
        removeTwinTracks()
        if (cleaning.merges) merge()
        if (cleaning.shorts) removeShorts()
        if (cleaning.tracksInPads) removeTracksInPads()
        if (cleaning.looseTracks || cleaning.looseVias) {
            val count = done.size
            removeLoose()
            if (cleaning.merges && done.size > count) merge()
        }
        return joined to done
    }

    private fun mayGo(handle: Int, item: BoardItem): Boolean =
        !item.isLocked && handle !in inStacks && cleaning.only?.contains(handle) != false

    private inline fun <reified T : BoardItem> free(): List<Pair<Int, T>> = buildList {
        board.items.forEach { handle, item -> if (item is T && mayGo(handle, item)) add(handle to item) }
    }

    private fun remove(found: List<Cleaned>) {
        if (found.isEmpty()) return
        done += found
        joined = joined.after(board.edited { found.mapTo(LinkedHashSet()) { it.items.first() }.forEach(::remove) })
    }

    /** Of the items that are alike in [likeness] all but the last go, or all but those that have to stay. */
    private inline fun <reified T : BoardItem> twins(kind: Cleaned.Kind, crossinline likeness: (T) -> Any?): List<Cleaned> {
        val groups = LinkedHashMap<Any, MutableList<Int>>()
        board.items.forEach { handle, item ->
            if (item is T) likeness(item)?.let { groups.getOrPut(it) { ArrayList(1) } += handle }
        }
        return groups.values.filter { it.size > 1 }.flatMap { group ->
            val (free, held) = group.partition { mayGo(it, board.items[it]) }
            val kept = held.lastOrNull() ?: free.last()
            free.filter { it != kept }.map { Cleaned(kind, listOf(it, kept)) }
        }
    }

    private fun removeTwinVias() {
        remove(twins<Via>(Cleaned.Kind.REDUNDANT_VIA) { listOf(it.at, it.kind, it.layers) })
        val copper = board.layers.enabled.copper
        remove(
            free<Via>().mapNotNull { (handle, _) ->
                val pad = neighbours(handle).firstOrNull { it is Node.PadNode && it.pad.pad.layers.copper.containsAll(copper) }
                pad?.let { Cleaned(Cleaned.Kind.REDUNDANT_VIA, listOf(handle, it.key.handle)) }
            },
        )
    }

    private fun removePoints() =
        remove(free<Track>().filter { (_, track) -> track.isPoint }.map { Cleaned(Cleaned.Kind.POINT_TRACK, listOf(it.first)) })

    private fun removeTwinTracks() = remove(
        twins<TrackSegment>(Cleaned.Kind.DUPLICATE_TRACK) { track ->
            if (track.isPoint) null else listOf(minOf(track.start, track.end), maxOf(track.start, track.end), track.width, track.layer)
        },
    )

    private val Track.isPoint: Boolean get() = this is TrackSegment && start == end

    private fun neighbours(handle: Int): List<Node> = joined.nodes(ItemKey(handle)).flatMap(joined::neighbours)

    private fun removeShorts() = remove(
        (free<Track>() + free<Via>()).sortedBy { it.first }.flatMap { (handle, item) ->
            val kind = if (item is Via) Cleaned.Kind.SHORTING_VIA else Cleaned.Kind.SHORTING_TRACK
            val net = joined.nodes(ItemKey(handle)).firstOrNull()?.net
            neighbours(handle).filter { it.net != net && it !is Node.Island && it !is Node.ShapeNode }
                .map { Cleaned(kind, listOf(handle, it.key.handle)) }
        },
    )

    private fun removeTracksInPads() = remove(
        free<Track>().mapNotNull { (handle, track) ->
            val pad = neighbours(handle).firstOrNull { it is Node.PadNode && track.isIn(it) }
            pad?.let { Cleaned(Cleaned.Kind.TRACK_IN_PAD, listOf(handle, it.key.handle)) }
        },
    )

    private fun Track.isIn(node: Node.PadNode): Boolean {
        if (!node.covers(start) || !node.covers(end)) return false
        val area: PolygonSet = shape().toPolygons(CURVE_ERROR, ErrorSide.INSIDE)
        area.subtract(node.pad.area(layer, 0, CURVE_ERROR, ErrorSide.INSIDE))
        return area.isEmpty()
    }

    /**
     * Takes away what has a loose end until nothing has. Only what was joined to something that went can have a new one. A via without
     * a net may stand alone, but not where that is so only now.
     */
    private fun removeLoose() {
        var isFirst = true
        var suspects: Collection<Int> = buildList { board.items.forEach { handle, item -> if (item is Track || item is Via) add(handle) } }
        while (suspects.isNotEmpty()) {
            val loose = suspects.filter { handle ->
                val item = board.items[handle]
                val isWanted = if (item is Via) cleaning.looseVias else cleaning.looseTracks
                isWanted && mayGo(handle, item) &&
                    (joined.looseEnd(ItemKey(handle), isPadEnough = false) != null || (!isFirst && neighbours(handle).isEmpty()))
            }
            val around = loose.flatMapTo(HashSet()) { handle -> neighbours(handle).map { it.key.handle } }.sorted()
            remove(
                loose.map { handle ->
                    val kind = if (board.items[handle] is Via) Cleaned.Kind.LOOSE_VIA else Cleaned.Kind.LOOSE_TRACK
                    Cleaned(kind, listOf(handle))
                },
            )
            isFirst = false
            suspects = around.filter { handle -> board.items.find(handle).let { it is Track || it is Via } }
        }
    }

    /**
     * Makes one line of two that go on from each other, until there are no more such. In each round no line is changed whose
     * neighbours were, so that what is joined to it is known.
     */
    private fun merge() {
        var suspects: Collection<Int> = buildList { board.items.forEach { handle, item -> if (item is TrackSegment) add(handle) } }
        while (suspects.isNotEmpty()) {
            val merged = LinkedHashMap<Int, TrackSegment>()
            val found = ArrayList<Cleaned>()
            val touched = HashSet<Int>()
            val left = ArrayList<Int>()
            for (first in suspects) {
                val second = partner(first) ?: continue
                val around = (neighbours(first) + neighbours(second)).map { it.key.handle }
                if (first in touched || second in touched || around.any { it in touched && board.items[it] is TrackSegment }) {
                    left += first
                    continue
                }
                merged[first] = checkNotNull(mergedLine(first, second))
                found += Cleaned(Cleaned.Kind.MERGED_TRACKS, listOf(first, second))
                touched += first
                touched += second
                left += first
                left += around.filter { board.items[it] is TrackSegment }
            }
            if (found.isEmpty()) return
            done += found
            joined = joined.after(
                board.edited {
                    merged.forEach { (handle, track) -> set(handle, track) }
                    found.forEach { remove(it.items[1]) }
                },
            )
            suspects = left.distinct().filter { it in board.items }.sorted()
        }
    }

    /** A line that the one at [handle] can be made one with. The two find each other from the one with the lower handle. */
    private fun partner(handle: Int): Int? {
        val track = board.items[handle] as? TrackSegment ?: return null
        if (!mayGo(handle, track)) return null
        return neighbours(handle).map { it.key.handle }.firstOrNull { other ->
            val line = board.items[other] as? TrackSegment
            other > handle && line != null && mayGo(other, line) && line.width == track.width && track.isInLineWith(line) &&
                mergedLine(handle, other) != null
        }
    }

    /** The two lines as one, or null where something is joined to an end that would not be one any more. */
    private fun mergedLine(first: Int, second: Int): TrackSegment? {
        val one = board.items[first] as TrackSegment
        val other = board.items[second] as TrackSegment
        val box = Box.ofCorners(one.start, one.end).merged(Box.ofCorners(other.start, other.end))
        val falls = (one.start.x > one.end.x) == (one.start.y > one.end.y)
        val start = Point(box.left, if (falls) box.top else box.bottom)
        val end = Point(box.right, if (falls) box.bottom else box.top)
        val pair = setOf(first, second)
        val held = joints(first, one, pair) + joints(second, other, pair)
        return if (held.size <= 2 && held.all { it == start || it == end }) one.copy(start = start, end = end) else null
    }

    /** The ends of [track] that something of its net but [pair] is joined to. Zones do not count, as they are all along it. */
    private fun joints(handle: Int, track: TrackSegment, pair: Set<Int>): List<Point> {
        val others = neighbours(handle).filter { it.key.handle !in pair && it !is Node.Island && it.net == track.net }
        val reach = (track.width + 1) / 2
        return listOf(track.start, track.end).filter { end ->
            others.any { if (it is Node.TrackNode || it is Node.ViaNode) end in it.joints else it.covers(end, reach) }
        }
    }

    private fun TrackSegment.isInLineWith(other: TrackSegment): Boolean {
        val own = Segment(start, end)
        val others = Segment(other.start, other.end)
        val (long, short) = if (own.squaredLength < others.squaredLength) others to own else own to others
        return !long.isPoint && long.lineDistance(short.a) <= 1 && long.lineDistance(short.b) <= 1
    }

    private companion object {
        const val CURVE_ERROR = 5000
    }
}

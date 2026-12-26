package dittotrace.board.zones.teardrops

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.Nets
import dittotrace.board.TeardropStyle
import dittotrace.board.Track
import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.ZoneFill
import dittotrace.board.ZoneJoin
import dittotrace.board.ZoneStyle
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.connectivity.Node
import dittotrace.board.length
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.board.zones.ZoneFiller
import dittotrace.board.zones.ZoneRings
import dittotrace.board.zones.place
import dittotrace.board.zones.widestClearance
import dittotrace.geometry.Arc
import dittotrace.geometry.Box
import dittotrace.geometry.BoxTree
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.inflate
import dittotrace.geometry.toList
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import dittotrace.work.Progress
import dittotrace.work.Stages
import dittotrace.work.StopSign
import dittotrace.work.mapInParallel
import kotlin.math.max

/** The priority of the first teardrop on a layer, which is above that of any other zone. */
private const val FIRST_PRIORITY = 30_000
private const val LEAST_WIDTH = 25_400
private const val LEAST_FILTER = 0.1

/** How many times as long as making the teardrops it takes to fill the zones about them. */
private const val FILL_WEIGHT = 9

/** Makes the teardrops that pads, vias and tracks of the board of [book] ask for: zones that widen tracks where they end. */
class Teardrops(private val book: RuleBook, private val stop: StopSign = StopSign.NEVER, private val progress: Progress = Progress.NONE) {
    private val facts = book.facts
    private val board = facts.board
    private val view = facts.view
    private val tracks: List<TrackItem>

    init {
        val tracks = ArrayList<TrackItem>()
        view.forEach { if (it is TrackItem) tracks += it }
        this.tracks = tracks.sortedBy { it.item.id }
    }

    /** Whether anything asks for teardrops, or has some. */
    val areUsed: Boolean get() = book.settings.trackTeardrops.isOn || board.items.items.any { item ->
        when (item) {
            is Via -> item.teardrops.isOn
            is Footprint -> item.pads.any { it.teardrops.isOn }
            is Zone -> item.teardrop != null
            else -> false
        }
    }

    /** The board with all of its teardrops made anew. Pads that a zone joins as well get theirs by how the zones are filled now. */
    fun remade(): Board = remade(isBeforeFill = false, progress).board

    private fun remade(isBeforeFill: Boolean, progress: Progress): Made {
        if (board.hasOldTeardrops) return Made(board, emptySet(), emptyList()).also { progress.report(1.0) }
        return Run(facts.zones.filterTo(HashSet()) { it.isTeardrop }, isBeforeFill, stale = null, progress).made()
    }

    /** The board with new teardrops and all zones filled about them. */
    fun filled(): ZoneFiller.Result {
        val stages = Stages(progress, listOf(1, FILL_WEIGHT))
        val made = remade(isBeforeFill = true, stages.part(0))
        val filler = ZoneFiller(book.after(made.board), stop, stages.part(1))
        val result = filler.fill()
        // Whether a zone joins a pad and its track is only known now.
        val after = book.after(result.board)
        val connectivity = after.facts.connectivity.value
        val dropped = made.waiting.filter { connectivity.isInOneZone(it.pad, it.track) }.flatMap { it.zones }.toSet()
        if (dropped.isEmpty()) return result
        val nets = dropped.mapTo(HashSet()) { handle -> (result.board.items[handle] as Zone).net }
        val kept = result.board.edited { dropped.forEach(::remove) }
        return ZoneFiller.Result(
            ZoneFiller(after.after(kept), stop).withoutIslands(nets).prioritized(made.copper - dropped),
            result.settled,
        )
    }

    /**
     * The board with the teardrops that suit it, made from those it had [before] the last edit: only where a pad, via or track
     * changed, or other copper near a teardrop, are there new ones.
     */
    fun updated(before: BoardFacts): Board {
        if (board.hasOldTeardrops || !areUsed) return board
        val stale = StaleTeardrops(facts, widestClearance(book), book.settings.trackTeardrops)
        stale.addChanges(before)
        while (true) {
            val gone = stale.zones()
            val made = Run(gone, isBeforeFill = false, stale, Progress.NONE).made()
            // A teardrop that is not as it was changes what room there is for those made after it.
            val old = gone.filter { it.item.isOnCopper }.map(::Outlined).toSet()
            val new = made.copper.map { Outlined(ZoneItem(ItemKey(it), made.board.items[it] as Zone)) }.toSet()
            if (((old - new) + (new - old)).count { stale.add(it.zone.layers.first(), it.zone.box) } == 0) return made.board
        }
    }

    /** A teardrop, equal to those with its id, layer and corners. */
    private class Outlined(val zone: ZoneItem) {
        private val corners = zone.item.outline?.outline?.points?.toList()

        override fun equals(other: Any?): Boolean =
            other is Outlined && other.zone.item.id == zone.item.id && other.zone.layers == zone.layers && other.corners == corners

        override fun hashCode(): Int = zone.item.id.hashCode()
    }

    /** Teardrops in the [zones] of a board that are only wanted if no zone joins the [pad] and the [track]. */
    private class Waiting(val zones: List<Int>, val pad: ItemKey, val track: ItemKey)

    /** A [board] with new teardrops, those on [copper] by their handles. */
    private class Made(val board: Board, val copper: Set<Int>, val waiting: List<Waiting>)

    private class Wanted(
        val style: TeardropStyle,
        val place: TeardropPlace,
        /** Whether it is only wanted if no zone joins the pad and the track. */
        val isWaiting: Boolean = false,
    )

    private fun Connectivity.isInOneZone(pad: ItemKey, track: ItemKey): Boolean {
        val item = board.items[track.handle] as Track
        return nodes(pad).flatMap(::neighbours).any { node ->
            node is Node.Island && node.layer == item.layer && node.net == item.net && node.key.part == ItemKey.Part.WHOLE &&
                (board.items[node.key.handle] as Zone).teardrop == null && neighbours(node).any { it.key == track }
        }
    }

    /** Makes the teardrops at all [stale] places, or everywhere, without the zones that are [gone]. */
    private inner class Run(
        private val gone: Set<ZoneItem>,
        private val isBeforeFill: Boolean,
        private val stale: StaleTeardrops?,
        progress: Progress,
    ) {
        private val stages = Stages(progress, listOf(1))
        private val connectivity = facts.connectivity.value
        private val rings = ZoneRings(board, connectivity, emptyMap())
        private val reach = widestClearance(book)

        private fun fitter() = TeardropFitter(book, rings, reach, gone)

        fun made(): Made {
            val places = places()
            stages.begin(0, places.size)
            val found = mapInParallel(places.size, ::fitter) { fitter, i ->
                stop.check()
                places[i](fitter).map { it to fitter.fit(it.style, it.place) }.also { stages.step() }
            }.flatten().sortedWith(compareBy({ it.first.place.kind }, { it.first.place.id }))
            val added = Added()
            val fitter = fitter()
            val made = ArrayList<Pair<Wanted, List<Zone>>>()
            for ((wanted, first) in found) {
                if (first == null) continue
                val fitted = if (fitter.touches(wanted.place, first.areas, added)) fitter.fit(wanted.style, wanted.place, added) else first
                if (fitted == null) continue
                val zones = zones(wanted, fitted.outline)
                added.add(zones.first())
                made += wanted to zones
            }
            return result(made).also { stages.end() }
        }

        private fun result(made: List<Pair<Wanted, List<Zone>>>): Made {
            val waiting = ArrayList<Waiting>()
            val copper = HashSet<Int>()
            val after = board.edited {
                for (zone in gone) if (zone.parent == null) remove(zone.key.handle)
                for ((wanted, zones) in made) {
                    val handles = zones.map(::add)
                    copper += handles.first()
                    if (wanted.isWaiting) waiting += Waiting(handles, wanted.place.target.key, wanted.place.source.key)
                }
            }
            return Made(after.prioritized(copper), copper, waiting)
        }

        /** What finds the teardrops that are wanted, track by track. */
        private fun places(): List<(TeardropFitter) -> List<Wanted>> {
            if (stale == null) {
                return tracks.map { track -> { fitter -> holesAt(track).flatMap { toHole(fitter, track, it) } + toTracks(track) { true } } }
            }
            val atHoles = stale.holes.map { hole ->
                { fitter: TeardropFitter ->
                    connectivity.joinedTo(hole.key).mapNotNull { view[it] as? TrackItem }.flatMap { toHole(fitter, it, hole) }
                }
            }
            val nearEnds = LinkedHashSet<TrackItem>()
            for (end in stale.ends) {
                val track = view[end.track] as TrackItem
                forEachTrackAt(track, if (end.isStart) track.item.start else track.item.end) { nearEnds += it }
            }
            return atHoles + nearEnds.map { track -> { _: TeardropFitter -> toTracks(track) { it in stale.ends } } }
        }

        private fun holesAt(track: TrackItem): List<PlacedItem> =
            connectivity.joinedTo(track.key).mapNotNull { key -> view[key].takeIf { it is PadItem || it is ViaItem } }

        private inline fun forEachTrackAt(track: TrackItem, p: Point, crossinline action: (TrackItem) -> Unit) {
            view.forEach(track.item.layer, Box(p.x, p.y, p.x, p.y).inflated(TRACK_GAP)) { other ->
                if (other is TrackItem && other.net == track.net) action(other)
            }
        }

        private fun toHole(fitter: TeardropFitter, item: TrackItem, hole: PlacedItem): List<Wanted> {
            val track = item.item
            val style = if (hole is PadItem) hole.item.teardrops else (hole as ViaItem).item.teardrops
            val at = hole.place
            val end = fitter.end(hole, at, track.layer)
            val isWaiting = hole is PadItem && !style.isOnPadsInZones
            val isInZone = isWaiting && !isBeforeFill && connectivity.isInOneZone(hole.key, item.key)
            if (!style.isFor(track.width, end) || isInZone || !end.isEnteredBy(track)) return emptyList()
            val id = track.id xor hole.item.id
            fun wanted(id: Uuid, track: Track) =
                Wanted(style, TeardropPlace(id, Zone.Teardrop.AT_PAD, track, item, hole, at), isWaiting && isBeforeFill)
            val isEnd = end.coversHere(track.start) || end.coversHere(track.end)
            if (isEnd || !item.covers(at)) return listOf(wanted(id, track))
            // A track that goes on over the pad gets one from either side.
            val middle = track.nearestPoint(at)
            fun piece(from: Point) = TrackSegment(track.id, from, middle, track.width, track.layer, track.net)
            return listOf(wanted(id, piece(track.end)), wanted(id.next().next(), piece(track.start)))
        }

        /** Whether a track of [width] gets a teardrop of this style: it must be narrower than that and than [end]. */
        private fun TeardropStyle.isFor(width: Int, end: TeardropEnd): Boolean =
            isOn && widest !in 1..width && width < end.width * widthRatio && width < end.width * filterRatio

        private fun Track.nearestPoint(p: Point): Point =
            if (this is TrackArc) Arc(start, mid, end, 0).nearestPoint(p) else Segment(start, end).nearestPoint(p)

        /** Whether [track] is not all on the copper here, and does more than cut a corner of it. */
        private fun TeardropEnd.isEnteredBy(track: Track): Boolean {
            val startsOn = coversHere(track.start)
            val endsOn = coversHere(track.end)
            if (startsOn == endsOn || track !is TrackSegment) return !startsOn || !endsOn
            return (chord(track.start, track.end, if (startsOn) track.start else track.end) ?: Int.MAX_VALUE) >= track.width
        }

        private fun toTracks(item: TrackItem, isWanted: (TrackEnd) -> Boolean): List<Wanted> {
            val style = book.settings.trackTeardrops
            if (!style.isOn) return emptyList()
            val track = item.item
            val least = (track.width * (1.0 / max(style.filterRatio, LEAST_FILTER))).rounded()
            val wider = HashSet<TrackItem>()
            for (p in listOf(track.start, track.end)) {
                view.forEach(track.layer, Box(p.x, p.y, p.x, p.y).inflated(TRACK_GAP)) { other ->
                    val isWider = other is TrackItem && other.net == item.net && other.item.width > least
                    if (isWider && isAfter(other.item, track)) wider += other
                }
            }
            return wider.mapNotNull { other ->
                val end = listOf(other.item.start, other.item.end).firstOrNull { it.isNear(track.start) || it.isNear(track.end) }
                when {
                    end == null || track.length.toInt() <= other.item.width / 2 -> null
                    !isWanted(TrackEnd(other.key, isStart = end == other.item.start)) -> null
                    connectivity.joinedTo(item.key).any { key ->
                        view[key].let { (it is PadItem || it is ViaItem) && it.covers(end) }
                    } -> null
                    else -> Wanted(style, TeardropPlace(track.id xor other.item.id, Zone.Teardrop.AT_TRACK_END, track, item, other, end))
                }
            }
        }

        private fun isAfter(track: Track, other: Track) = compareValuesBy(track, other, { it.width }, { it.id }) > 0

        /** The teardrop on copper, and one for the opening in the mask if the track has that. */
        private fun zones(wanted: Wanted, line: Polyline): List<Zone> {
            val track = wanted.place.source.item
            val outline = Polygon(line)
            val style = ZoneStyle(minWidth = LEAST_WIDTH, islands = ZoneStyle.Islands.KEEP, edge = ZoneStyle.Edge.PLAIN, edgePitch = 0)
            fun zone(id: Uuid, layer: Layer, area: Polygon, net: Int, style: ZoneStyle) = Zone(
                id,
                area,
                LayerSet.of(layer),
                net,
                style = style,
                teardrop = wanted.place.kind,
                isFilled = true,
                fills = mapOf(layer to ZoneFill(PolygonSet(area.outline.copy()))),
            )
            val copper = zone(wanted.place.id, track.layer, outline, track.net, style.copy(clearance = 0, padJoin = ZoneJoin.SOLID))
            if (!track.hasMaskOpening || !track.layer.isOuterCopper) return listOf(copper)
            val margin = Judge(book).verdict(ConstraintKind.MASK_EXPANSION, wanted.place.source, null, track.layer)
            val expansion = max(if (margin.hasWanted) margin.wanted else 0, -track.width / 2)
            val opening = PolygonSet(outline.outline.copy())
            if (expansion != 0) opening.inflate(expansion, CornerStyle.SPIKED, book.settings.maxError)
            val layer = if (track.layer == Layer.FRONT_COPPER) Layer.FRONT_MASK else Layer.BACK_MASK
            val area = opening.polygons.firstOrNull() ?: return listOf(copper)
            return listOf(copper, zone(wanted.place.id.next(), layer, area, Nets.NONE, style.copy(minWidth = max(LEAST_WIDTH, expansion))))
        }
    }

    /** The teardrops that were made so far. */
    private class Added : AddedCopper {
        private val items = ArrayList<ZoneItem>()
        private val trees = HashMap<Layer, BoxTree>()

        fun add(zone: Zone) {
            val item = ZoneItem(ItemKey(-1 - items.size), zone)
            val layer = zone.layers.first()
            trees[layer] = (trees[layer] ?: BoxTree.EMPTY).with(items.size, item.box)
            items += item
        }

        override fun forEach(layer: Layer, box: Box, action: (PlacedItem) -> Unit) {
            trees[layer]?.forEach(box) { action(items[it]) }
        }
    }
}

/** The board with priorities for its [new] teardrops, on each layer the largest first, that no other teardrop there has. */
private fun Board.prioritized(new: Set<Int>): Board = edited {
    val board = this@prioritized
    val taken = HashSet<Pair<Layer, Int>>()
    val teardrops = ArrayList<Pair<Int, Zone>>()
    board.items.forEach { handle, item ->
        if (item !is Zone || item.teardrop == null) return@forEach
        if (handle in new) teardrops += handle to item else taken += item.layers.first() to item.priority
    }
    val order = teardrops.sortedWith(
        compareBy<Pair<Int, Zone>> { it.second.layers.first() }
            .thenByDescending { it.second.outline?.outline?.area ?: 0.0 }
            .thenBy { it.second.id },
    )
    var last: Layer? = null
    var priority = FIRST_PRIORITY
    for ((handle, zone) in order) {
        val layer = zone.layers.first()
        if (layer != last) priority = FIRST_PRIORITY
        last = layer
        while (layer to priority in taken) priority++
        set(handle, zone.copy(priority = priority++))
    }
}

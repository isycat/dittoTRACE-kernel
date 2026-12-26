package dittotrace.board.checks

import dittotrace.board.BoardShape
import dittotrace.board.ItemKey
import dittotrace.board.Nets
import dittotrace.board.Track
import dittotrace.board.TrackSegment
import dittotrace.board.ZoneJoin
import dittotrace.board.ZoneStyle
import dittotrace.board.connectivity.Node
import dittotrace.board.connectivity.looseEnd
import dittotrace.board.connectivity.looseIslands
import dittotrace.board.joints
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.shape
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.drawing.Figure
import dittotrace.drawing.area
import dittotrace.drawing.covers
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.RealPoint
import dittotrace.geometry.Segment
import dittotrace.geometry.covers
import dittotrace.geometry.crossings
import dittotrace.geometry.outline
import dittotrace.geometry.toReal
import dittotrace.model.Layer
import dittotrace.model.LayerSet

/** Ends of tracks, and vias, that nothing is joined to. */
internal object DanglingCheck : ItemCheck() {
    override val finds = listOf(BoardCheck.DANGLING_TRACK, BoardCheck.DANGLING_VIA)
    override val kinds = listOf(ConstraintKind.VIA_DANGLING)
    override val readsJoints: Boolean get() = true

    override fun check(item: PlacedItem, desk: Desk) {
        if (item !is TrackItem && item !is ViaItem) return
        val check = if (item is ViaItem) BoardCheck.DANGLING_VIA else BoardCheck.DANGLING_TRACK
        if (!desk.wants(check)) return
        val at = desk.connectivity.looseEnd(item.key, isPadEnough = true) ?: return
        val layer = if (item is ViaItem) item.item.first else (item.item as Track).layer
        val verdict = if (item is ViaItem) desk.verdict(ConstraintKind.VIA_DANGLING, item, null, layer) else null
        if (verdict?.isIgnored != true) desk.report(check, listOf(item), Place(at), layer, rule = verdict?.rule)
    }
}

/** Tracks that end where the copper of a hole was drilled away, or beside the middle of a via. */
internal object TrackEndCheck : ItemCheck() {
    override val finds = listOf(BoardCheck.TRACK_ON_POST_MACHINED_LAYER, BoardCheck.TRACK_OFF_VIA_CENTER)
    override val readsJoints: Boolean get() = true

    override fun check(item: PlacedItem, desk: Desk) {
        if (item !is TrackItem) return
        val joined = desk.connectivity.joinedTo(item.key).mapNotNull { desk.scope.view[it] }
        if (desk.wants(BoardCheck.TRACK_ON_POST_MACHINED_LAYER)) checkMachined(item, joined, desk)
        if (desk.wants(BoardCheck.TRACK_OFF_VIA_CENTER)) checkMiddle(item, joined.filterIsInstance<ViaItem>(), desk)
    }

    private fun checkMachined(item: TrackItem, joined: List<PlacedItem>, desk: Desk) {
        val track = item.item
        val other = joined.find { desk.scope.isMachined(it, track.layer) } ?: return
        val at = listOf(track.start, track.end).find { other.covers(it) } ?: Segment(track.start, track.end).center
        desk.report(BoardCheck.TRACK_ON_POST_MACHINED_LAYER, listOf(item, other), Place(at), track.layer)
    }

    private fun checkMiddle(item: TrackItem, vias: List<ViaItem>, desk: Desk) {
        val track = item.item
        val via = vias.filter { it.isMissedBy(track) && !hasTrackToMiddle(it, track.layer, desk) }.minByOrNull { it.item.id } ?: return
        val at = if (via.covers(track.start) && track.start != via.item.at) track.start else track.end
        desk.report(BoardCheck.TRACK_OFF_VIA_CENTER, listOf(item, via), Place(at), track.layer)
    }

    private fun ViaItem.isMissedBy(track: Track): Boolean = listOf(track.start, track.end).any { it != item.at && covers(it) }

    private fun hasTrackToMiddle(via: ViaItem, layer: Layer, desk: Desk): Boolean = desk.connectivity.joinedTo(via.key).any { key ->
        val track = (desk.scope.view[key] as? TrackItem)?.item
        track != null && track.layer == layer && (track.start == via.item.at || track.end == via.item.at)
    }
}

/** What of a net is not joined, and fills of zones that join nothing. */
internal object NetJointsCheck : NetCheck() {
    override val finds = listOf(BoardCheck.UNCONNECTED, BoardCheck.ISOLATED_COPPER)

    override fun check(net: Int, desk: Desk) {
        val scope = desk.scope
        val wiring = desk.connectivity.wiring(net)
        for (gap in wiring.gaps) {
            val items = listOfNotNull(scope.view[gap.from.node.key], scope.view[gap.to.node.key])
            desk.report(BoardCheck.UNCONNECTED, items, Place(gap.from.at, Violation.Span(gap.from.at, gap.to.at)))
        }
        if (net == Nets.NONE || !desk.wants(BoardCheck.ISOLATED_COPPER)) return
        val zones = wiring.clusters.flatMap { it.nodes }.filterIsInstance<Node.Island>().mapTo(HashSet()) { it.key.handle }
        for (handle in zones.sorted()) {
            val zone = scope.view[ItemKey(handle)] as? ZoneItem ?: continue
            val isWhole = zone.item.style.mode != ZoneStyle.Mode.THIEVING && zone.item.teardrop == null
            if (isWhole) reportIslands(zone, desk)
        }
    }

    private fun reportIslands(zone: ZoneItem, desk: Desk) {
        for ((layer, islands) in desk.looseIslands(zone.key.handle)) {
            val fill = zone.item.fills[layer]?.polygons ?: continue
            for (number in islands.unconnected) {
                desk.report(BoardCheck.ISOLATED_COPPER, listOf(zone), Place(fill.outline(number)[0]), layer)
            }
        }
    }
}

/** Two joined tracks that make too sharp or too wide an angle. */
internal object TrackAngleCheck : ItemCheck() {
    override val finds = listOf(BoardCheck.TRACK_ANGLE)
    override val kinds = listOf(ConstraintKind.TRACK_ANGLE)
    override val readsJoints: Boolean get() = true

    override fun isNeeded(scope: CheckScope): Boolean = scope.book.has(ConstraintKind.TRACK_ANGLE)

    override fun check(item: PlacedItem, desk: Desk) {
        val track = item.item as? TrackSegment ?: return
        for (key in desk.connectivity.joinedTo(item.key)) {
            val other = desk.scope.view[key]
            val otherTrack = other?.item as? TrackSegment ?: continue
            val at = Segment(track.start, track.end).crossing(Segment(otherTrack.start, otherTrack.end))
            if (at != null && !isOnPad(at, track.layer, desk)) check(item, other, at, desk)
        }
    }

    private fun isOnPad(at: Point, layer: Layer, desk: Desk): Boolean {
        var isOnPad = false
        desk.scope.view.forEach(layer, Box.ofCorners(at, at)) { if (it is PadItem && it.covers(at)) isOnPad = true }
        return isOnPad
    }

    /** Looks at the angle between two straight tracks that meet at [at]. */
    private fun check(item: PlacedItem, other: PlacedItem, at: Point, desk: Desk) {
        val track = item.item as TrackSegment
        val otherTrack = other.item as TrackSegment
        val verdict = desk.verdict(ConstraintKind.TRACK_ANGLE, item, other, track.layer)
        if (verdict.isIgnored) return
        val from = track.directionFrom(at)
        val to = otherTrack.directionFrom(at)
        val isPassing = listOf(track, otherTrack).any { it.start != at && it.end != at }
        val degrees = Angle.arccos(from.dot(to)).degrees.let { if (isPassing && it > QUARTER) it - QUARTER else it }
        val (what, limit) = when {
            verdict.hasLeast && degrees < verdict.least -> "min angle" to verdict.least
            verdict.hasMost && degrees > verdict.most -> "max angle" to verdict.most
            else -> return
        }
        val (shownLimit, shownActual) = angleMeasures(limit.toDouble(), degrees)
        val detail = "${verdict.title} $what $shownLimit; actual $shownActual"
        desk.report(BoardCheck.TRACK_ANGLE, listOf(item, other), Place(at), track.layer, detail, verdict.rule)
    }

    private const val QUARTER = 90.0

    private fun TrackSegment.directionFrom(at: Point): RealPoint {
        val way = (if (end == at) start - end else end - start).toReal()
        return way / way.length
    }
}

/** Pads in zones that too few spokes join to the fill about them. */
internal object ThermalCheck : WatchfulCheck() {
    override val finds = listOf(BoardCheck.STARVED_THERMAL)
    override val kinds = listOf(
        ConstraintKind.ZONE_CONNECTION,
        ConstraintKind.LEAST_SPOKES,
        ConstraintKind.THERMAL_GAP,
    )
    override val readsJoints: Boolean get() = true

    private const val ROUGH_ERROR = 20_000

    override fun watches(item: PlacedItem): Boolean = item is PadItem

    // A pad that no spoke reaches is not joined to the zone, so it is found by where it is.
    override fun layersTouched(item: PlacedItem, scope: CheckScope): LayerSet =
        if (item is ZoneItem) item.layers and scope.copper else LayerSet.NONE

    override fun check(item: PlacedItem, desk: Desk) {
        if (item !is PadItem || item.net <= Nets.NONE) return
        for (layer in desk.scope.copper) {
            if (!desk.scope.hasRing(item, layer)) continue
            desk.scope.view.forEach(layer, item.box) { zone ->
                val isMeant = zone is ZoneItem && zone.item.rule == null && zone.item.teardrop == null && zone.net == item.net
                if (isMeant) check(item, zone, layer, desk)
            }
        }
    }

    private fun check(pad: PadItem, zone: ZoneItem, layer: Layer, desk: Desk) {
        if (desk.judge.zoneJoin(pad, zone, layer).zoneJoin != ZoneJoin.SPOKES) return
        val verdict = desk.verdict(ConstraintKind.LEAST_SPOKES, pad, zone, layer)
        val fill = zone.item.fills[layer]?.polygons?.takeIf { verdict.asksForRoom } ?: return
        val gap = desk.verdict(ConstraintKind.THERMAL_GAP, pad, zone, layer).floor
        val ring = pad.placed.area(layer, gap / 2, ROUGH_ERROR, ErrorSide.OUTSIDE).outline(0)
        val spokes = Spokes(ring, fill, desk.looseIslands(zone.key.handle)[layer]?.joinedOnce.orEmpty())
        if (spokes.joining == 0 && spokes.lost == 0) return
        val drawn = pad.placed.pad.stack.shape(layer).primitives.count { it.isGuide && it.figure is Figure.Segment }
        val wanted = if (drawn > 0) drawn else verdict.floor
        if (drawn == 0 && spokes.joining < wanted) {
            spokes.joining += drawnSpokes(pad, ring, fill, layer, desk)
            spokes.countLostIfNoOther()
        }
        if (spokes.joining >= wanted) return
        val what = if (drawn > 0) "custom spoke count" else "min spoke count"
        val name = desk.scope.facts.layerName(layer)
        val detail = if (spokes.lost > 0) {
            "layer $name; ${spokes.lost} spokes connected to isolated island"
        } else {
            "layer $name; ${verdict.title} $what $wanted; actual ${spokes.joining}"
        }
        val place = Place(if (spokes.lost > 0) spokes.lostAt else pad.place)
        desk.report(BoardCheck.STARVED_THERMAL, listOf(zone, pad), place, layer, detail, verdict.rule)
    }

    /** How often a [fill] crosses the [ring] about a pad, where the outlines in [once] join nothing but the pad. */
    private class Spokes(ring: Polyline, fill: PolygonSet, once: Collection<Int>) {
        var joining = 0
        var lost = 0
            private set
        var lostAt = Point.ZERO
            private set

        init {
            for (i in 0 until fill.outlineCount) {
                val outline = fill.outline(i)
                val crossings = if (outline.box.intersects(ring.box)) outline.crossings(ring).map { it.at }.distinct() else emptyList()
                if (crossings.size >= 2) add(crossings, isLost = i in once)
            }
        }

        private fun add(crossings: List<Point>, isLost: Boolean) {
            if (isLost) {
                lost += crossings.size / 2
                lostAt = Segment(crossings[0], crossings[1]).center
            } else {
                joining += crossings.size / 2
            }
        }

        fun countLostIfNoOther() {
            if (joining > 0) return
            joining = lost
            lost = 0
        }
    }

    /** How many tracks and drawn lines go from the inside of the [ring] about the pad to the [fill]. */
    private fun drawnSpokes(pad: PadItem, ring: Polyline, fill: PolygonSet, layer: Layer, desk: Desk): Int =
        desk.connectivity.joinedTo(pad.key).count { key ->
            when (val item = desk.scope.view[key]?.item) {
                is Track -> when {
                    ring.contains(item.start) -> fill.covers(item.end)
                    ring.contains(item.end) -> fill.covers(item.start)
                    else -> false
                }
                is BoardShape -> layer == item.layer && item.joints.let { joints ->
                    joints.find { ring.contains(it) }?.let { inner -> joints.any { it != inner && fill.covers(it) } } == true
                }
                else -> false
            }
        }
}

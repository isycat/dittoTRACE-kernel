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
import dittotrace.geometry.toReal
import dittotrace.model.Layer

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
        val zones = HashSet<Int>()
        for (cluster in wiring.clusters) cluster.nodes.forEach { node -> if (node is Node.Island) zones += node.key.handle }
        for (handle in zones.sorted()) {
            val zone = scope.view[ItemKey(handle)] as? ZoneItem ?: continue
            if (zone.item.style.mode == ZoneStyle.Mode.THIEVING || zone.item.teardrop != null) continue
            for ((layer, islands) in desk.looseIslands(handle)) {
                for (number in islands.unconnected) {
                    val fill = zone.item.fills[layer]?.polygons ?: continue
                    desk.report(BoardCheck.ISOLATED_COPPER, listOf(zone), Place(fill.outline(number)[0]), layer)
                }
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
            val other = desk.scope.view[key] ?: continue
            val otherTrack = other.item as? TrackSegment ?: continue
            val at = Segment(track.start, track.end).crossing(Segment(otherTrack.start, otherTrack.end)) ?: continue
            if (!isOnPad(at, track.layer, desk)) check(item, track, other, otherTrack, at, desk)
        }
    }

    private fun isOnPad(at: Point, layer: Layer, desk: Desk): Boolean {
        var isOnPad = false
        desk.scope.view.forEach(layer, Box.ofCorners(at, at)) { if (it is PadItem && it.covers(at)) isOnPad = true }
        return isOnPad
    }

    private fun check(item: PlacedItem, track: TrackSegment, other: PlacedItem, otherTrack: TrackSegment, at: Point, desk: Desk) {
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
internal object ThermalCheck : ItemCheck() {
    override val finds = listOf(BoardCheck.STARVED_THERMAL)
    override val kinds = listOf(
        ConstraintKind.ZONE_CONNECTION,
        ConstraintKind.LEAST_SPOKES,
        ConstraintKind.THERMAL_GAP,
    )
    override val readsJoints: Boolean get() = true

    private const val ROUGH_ERROR = 20_000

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
        val least = verdict.floor
        val fill = zone.item.fills[layer]?.polygons ?: return
        if (verdict.isIgnored || least <= 0) return
        val gap = desk.verdict(ConstraintKind.THERMAL_GAP, pad, zone, layer).floor
        val ring = pad.placed.area(layer, gap / 2, ROUGH_ERROR, ErrorSide.OUTSIDE).outline(0)
        val once = desk.looseIslands(zone.key.handle)[layer]?.joinedOnce.orEmpty()
        var spokes = 0
        var lost = 0
        var lostAt = pad.place
        for (i in 0 until fill.outlineCount) {
            val outline = fill.outline(i)
            if (!outline.box.intersects(ring.box)) continue
            val crossings = outline.crossings(ring).map { it.at }.distinct()
            if (crossings.size < 2) continue
            if (i in once) {
                lost += crossings.size / 2
                lostAt = Segment(crossings[0], crossings[1]).center
            } else {
                spokes += crossings.size / 2
            }
        }
        if (spokes == 0 && lost == 0) return
        val drawn = pad.placed.pad.stack.shape(layer).primitives.count { it.isGuide && it.figure is Figure.Segment }
        val name = desk.scope.facts.layerName(layer)
        val wanted = if (drawn > 0) drawn else least
        if (spokes >= wanted) return
        if (drawn == 0) {
            spokes += drawnSpokes(pad, ring, fill, layer, desk)
            if (spokes == 0) {
                spokes = lost
                lost = 0
            }
            if (spokes >= wanted) return
        }
        val what = if (drawn > 0) "custom spoke count" else "min spoke count"
        val detail = if (lost > 0) {
            "layer $name; $lost spokes connected to isolated island"
        } else {
            "layer $name; ${verdict.title} $what $wanted; actual $spokes"
        }
        desk.report(BoardCheck.STARVED_THERMAL, listOf(zone, pad), Place(if (lost > 0) lostAt else pad.place), layer, detail, verdict.rule)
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

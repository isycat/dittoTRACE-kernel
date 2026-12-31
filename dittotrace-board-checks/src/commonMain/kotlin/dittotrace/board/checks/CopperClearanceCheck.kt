package dittotrace.board.checks

import dittotrace.board.Barcode
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.ItemKey
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.TrackSegment
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Verdict
import dittotrace.board.rules.isConnected
import dittotrace.board.rules.tieGroups
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.Segment
import dittotrace.geometry.Shape
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.collides
import dittotrace.model.Layer
import kotlin.math.max

/** Whether copper of different nets keeps apart, and off holes. */
internal object CopperClearanceCheck : ItemCheck() {
    override val finds = listOf(BoardCheck.CLEARANCE, BoardCheck.SHORT, BoardCheck.TRACKS_CROSSING, BoardCheck.HOLE_CLEARANCE)
    override val kinds = listOf(ConstraintKind.CLEARANCE, ConstraintKind.HOLE_CLEARANCE)

    override fun reach(scope: CheckScope): Int = max(scope.reach(ConstraintKind.CLEARANCE), scope.reach(ConstraintKind.HOLE_CLEARANCE))

    override fun check(item: PlacedItem, desk: Desk) {
        if (item is FootprintItem || !item.isDrawn) return
        val scope = desk.scope
        val near = item.box.inflated(reach(scope))
        for (layer in if (item.hole != null) scope.copper else item.layers and scope.copper) {
            scope.view.forEach(layer, near) { if (it.isDrawn && desk.isMine(it)) Pair(desk, item, it, layer).check() }
        }
        val isOffSome = item.hole != null && !item.layers.containsAll(scope.copper)
        scope.view.forEachDrilled(near) { other ->
            if ((other.layers.containsAll(scope.copper) && !isOffSome) || other === item || !desk.isMine(other)) return@forEachDrilled
            // Where the other is not found by the layers it is on.
            for (layer in scope.copper) {
                if (layer !in other.layers && (item.hole != null || layer in item.layers)) Pair(desk, item, other, layer).check()
            }
        }
    }
}

/** Whether nothing but a track has joined the pad, which is to be left open, so that it can be on the net of that. */
internal fun PadItem.isFree(facts: BoardFacts): Boolean = item.pinType == "free" && isOpen(facts)

/** Whether the net says that the pad is to be left open. */
private fun PadItem.isOpen(facts: BoardFacts): Boolean = facts.netName(net).substringAfterLast('/').startsWith("unconnected-(")

/** Whether the copper of a net tie at [place] joins [net] to [item], which is a part of the tie. */
private fun Desk.isTied(net: Int, layer: Layer, item: PlacedItem, place: dittotrace.geometry.Point): Boolean {
    val footprint = item.parent?.takeIf { it.item.isNetTie } ?: return false
    val groups = footprint.item.tieGroups()
    return footprint.pads.any {
        it.item.number in groups && it.net == net && it.shape(layer).collides(place, Desk.EPSILON)
    }
}

/** Two items on a [layer], one after the other by their ids. */
private class Pair(private val desk: Desk, one: PlacedItem, two: PlacedItem, private val layer: Layer) {
    private val scope = desk.scope
    private val isInOrder = one.item.id <= two.item.id
    private val a = if (isInOrder) one else two
    private val b = if (isInOrder) two else one

    fun check() {
        val zone = b as? ZoneItem ?: a as? ZoneItem
        when {
            a is ZoneItem && b is ZoneItem -> ofZones(a, b)
            zone != null -> ofZone(if (zone === a) b else a, zone)
            !isFirstLayer() -> Unit
            a.isRouted || b.isRouted -> {
                val track = if (a.isRouted) a else b
                val other = if (track === a) b else a
                if (!(other.isConnected && other.net == track.net) && !isJoinedByFreePad(track, other)) ofItems()
            }
            a.isGraphic || b.isGraphic -> ofGraphics()
            a is PadItem && b is PadItem -> ofPads(a, b)
            a is PadItem && b.item !is BoardTextBox -> ofPadAndText(a, b)
            b is PadItem && a.item !is BoardTextBox -> ofPadAndText(b, a)
        }
    }

    private val PlacedItem.isRouted: Boolean get() = this is TrackItem || this is ViaItem

    private val PlacedItem.isGraphic: Boolean get() = item is BoardShape || item is Barcode

    /** Two holes with the same copper on all layers are looked at on the first layer that both are on. */
    private fun isFirstLayer(): Boolean {
        if (a.stack == null || b.stack == null || !a.isUniform || !b.isUniform) return true
        val shared = a.layers and b.layers and scope.copper
        return shared.isEmpty() || layer !in shared || layer == shared.first()
    }

    private fun isJoinedByFreePad(track: PlacedItem, other: PlacedItem): Boolean {
        if (other !is PadItem || !other.isFree(scope.facts)) return false
        var first: PlacedItem? = null
        for (on in if (other.hole != null) scope.copper else other.layers and scope.copper) {
            scope.view.forEach(on, other.box) { near ->
                val isEarlier = near.isRouted && near.net != other.net && first.let { it == null || near.item.id < it.item.id }
                if (isEarlier && other.shape(on).collides(near.shape(on)!!)) first = near
            }
        }
        return first?.net == track.net
    }

    private fun ofGraphics() {
        val isOfOneFootprint = a.parent != null && a.parent === b.parent
        if (a.item is BoardShape && b.item is BoardShape && isOfOneFootprint) return
        val net = if (a.isConnected) a.net else 0
        if (net != 0 && b.isConnected && net == b.net) return
        ofItems()
    }

    private fun ofItems() {
        val shapeA = scope.shape(a, layer) ?: return
        val shapeB = scope.shape(b, layer) ?: return
        val isOfOneNet = if (a.isConnected && b.isConnected) a.net == b.net else !a.isConnected && !b.isConnected
        if (!isOfOneNet && !a.isBareHole && !b.isBareHole && !checkCopper(shapeA, shapeB)) return
        if (a.hole == null && b.hole == null) return
        checkHole(a, shapeA, b)
        checkHole(b, shapeB, a)
    }

    /** Whether there is only a hole without copper on the layer. */
    private val PlacedItem.isBareHole: Boolean get() =
        this is PadItem && item.kind == Pad.Kind.HOLE && !scope.hasRing(this, layer)

    /** Whether holes are of interest after this. */
    private fun checkCopper(shapeA: Shape, shapeB: Shape): Boolean {
        val verdict = desk.verdict(ConstraintKind.CLEARANCE, a, b, layer)
        if (verdict.isIgnored || verdict.floor <= 0) return true
        val trackA = a.item as? TrackSegment
        val trackB = b.item as? TrackSegment
        if (trackA != null && trackB != null) {
            Segment(trackA.start, trackA.end).crossing(Segment(trackB.start, trackB.end))?.let {
                desk.report(BoardCheck.TRACKS_CROSSING, listOf(a, b), Place(it), layer, rule = verdict.rule)
                return false
            }
        }
        val contact = desk.contact
        if (!shapeA.collides(shapeB, max(0, verdict.floor - Desk.EPSILON), contact)) return true
        val at = contact.at
        val isTied = (a.isConnected && desk.isTied(a.net, layer, b, at)) || (b.isConnected && desk.isTied(b.net, layer, a, at))
        when {
            isTied -> Unit
            contact.distance == 0 && b.isConnected -> reportShort(Place(at))
            else -> reportNear(verdict, contact.distance, desk.between(shapeA, shapeB, contact.distance, at))
        }
        return true
    }

    private fun reportShort(place: Place, first: PlacedItem = a, second: PlacedItem = b, net: Int = first.net) = desk.report(
        BoardCheck.SHORT,
        listOf(first, second),
        place,
        layer,
        "nets ${scope.netTitle(net)} and ${scope.netTitle(second.net)}",
    )

    private fun reportNear(verdict: Verdict, distance: Int, place: Place, first: PlacedItem = a, second: PlacedItem = b) = desk.report(
        BoardCheck.CLEARANCE,
        listOf(first, second),
        place,
        layer,
        verdict.broken("clearance", verdict.floor, distance),
        verdict.rule,
    )

    /** Whether [item] keeps off the hole of [drilled]. */
    private fun checkHole(item: PlacedItem, shape: Shape, drilled: PlacedItem) {
        val hole = drilledHole(drilled) ?: return
        val net = if (drilled.isConnected) drilled.net else Nets.NONE
        if (desk.isTied(net, layer, item, hole.segment.center)) return
        val verdict = desk.verdict(ConstraintKind.HOLE_CLEARANCE, drilled, item, layer)
        checkHole(verdict, item, shape, drilled, hole)
    }

    private fun drilledHole(item: PlacedItem): ThickSegment? = if (item is ViaItem &&
        layer !in item.layers
    ) {
        null
    } else {
        scope.hole(item, layer)
    }

    private fun checkHole(verdict: Verdict, item: PlacedItem, shape: Shape, drilled: PlacedItem, hole: ThickSegment): Boolean {
        val contact = desk.contact
        if (verdict.isIgnored) return false
        if (!shape.collides(hole, max(0, verdict.floor - Desk.EPSILON), contact)) return false
        val place = desk.between(shape, hole, contact.distance, contact.at)
        reportHole(verdict, item, drilled, contact.distance, place)
        return true
    }

    private fun reportHole(verdict: Verdict, item: PlacedItem, drilled: PlacedItem, distance: Int, place: Place) {
        val detail = if (verdict.floor !=
            0
        ) {
            verdict.broken("clearance", verdict.floor, distance)
        } else {
            "${verdict.title} clearance 0.0000 mm; actual < 0"
        }
        desk.report(BoardCheck.HOLE_CLEARANCE, listOf(item, drilled), place, layer, detail, verdict.rule)
    }

    private fun ofPads(a: PadItem, b: PadItem) {
        val isInOneFootprint = a.parent === b.parent
        if (a.net != 0 && a.net == b.net) return
        val isOnePad = isInOneFootprint && a.item.number.isNotEmpty() && a.item.number == b.item.number
        val groups = if (isInOneFootprint && a.footprint?.isNetTie == true) a.footprint!!.tieGroups() else emptyMap()
        val isTied = groups[a.item.number].let { it != null && it == groups[b.item.number] }
        val hasCopper = !isTied && !a.isBareHole && !b.isBareHole
        if (isOnePad) {
            val areOpen = a.isOpen(scope.facts) && b.isOpen(scope.facts)
            if (hasCopper && a.net != 0 && a.net != b.net && !areOpen) reportShort(Place(b.placed.at))
            return
        }
        val shapeA = scope.shape(a, layer) ?: return
        val shapeB = scope.shape(b, layer) ?: return
        if (hasCopper && checkPadCopper(shapeA, shapeB)) return
        if (a.hole == null && b.hole == null) return
        val verdict = desk.verdict(ConstraintKind.HOLE_CLEARANCE, a, b, layer)
        if (verdict.floor <= 0) return
        val holeB = b.hole?.let { scope.hole(b, layer) }
        if (holeB != null && scope.hasRing(a, layer) && checkHole(verdict, a, shapeA, b, holeB)) return
        val holeA = a.hole?.let { scope.hole(a, layer) }
        if (holeA != null && scope.hasRing(b, layer)) checkHole(verdict, b, shapeB, a, holeA)
    }

    /** Whether the copper of two pads is too near. */
    private fun checkPadCopper(shapeA: Shape, shapeB: Shape): Boolean {
        val verdict = desk.verdict(ConstraintKind.CLEARANCE, a, b, layer)
        val contact = desk.contact
        if (verdict.isIgnored || verdict.floor <= 0) return false
        if (!shapeA.collides(shapeB, max(0, verdict.floor - Desk.EPSILON), contact)) return false
        if (desk.isTied(a.net, layer, b, contact.at)) return false
        if (contact.distance == 0 && a.net != 0 && b.net != 0) {
            reportShort(Place(contact.at))
        } else {
            reportNear(verdict, contact.distance, desk.between(shapeA, shapeB, contact.distance, contact.at))
        }
        return true
    }

    private fun ofPadAndText(pad: PadItem, text: PlacedItem) {
        if (pad.isBareHole) return
        val shape = scope.shape(pad, layer) ?: return
        val letters = text.shape(layer) ?: return
        val verdict = desk.verdict(ConstraintKind.CLEARANCE, pad, text, layer)
        val contact = desk.contact
        if (verdict.isIgnored || verdict.floor <= 0) return
        if (!shape.collides(letters, max(0, verdict.floor - Desk.EPSILON), contact) || desk.isTied(pad.net, layer, text, contact.at)) return
        reportNear(verdict, contact.distance, desk.between(shape, letters, contact.distance, contact.at), pad, text)
    }

    private fun ofZone(item: PlacedItem, zone: ZoneItem) {
        if (layer !in zone.layers || layer !in item.layers) return
        val fill = scope.fill(zone, layer) ?: return
        if (((item as? DrawnItem)?.item as? BoardText)?.isKnockout == true) return ofKnockout(item, zone)
        if (zone.net != 0 && item.isConnected && item.net == zone.net) return
        if (item.isGraphic && isTiedTo(item, zone)) return
        val shape = (if (scope.hasRing(item, layer)) item.shape(layer) else item.hole) ?: return
        val isBareHole = item is PadItem && item.item.kind != Pad.Kind.PLATED_HOLE && !scope.hasRing(item, layer)
        val contact = desk.contact
        if (!isBareHole) {
            val verdict = desk.verdict(ConstraintKind.CLEARANCE, item, zone, layer)
            val isBroken = !verdict.isIgnored && verdict.floor > 0 &&
                fill.collides(shape, max(0, verdict.floor - Desk.EPSILON), contact)
            if (isBroken) reportNear(verdict, contact.distance, placeInZone(shape, zone), item, zone)
        }
        val hole = item.hole?.let { drilledHole(item) } ?: return
        val verdict = desk.verdict(ConstraintKind.HOLE_CLEARANCE, item, zone, layer)
        val isBroken = !verdict.isIgnored && verdict.floor > 0 &&
            fill.collides(hole, max(0, verdict.floor - Desk.EPSILON), contact)
        if (isBroken) reportHole(verdict, item, zone, contact.distance, placeInZone(hole, zone))
    }

    private fun placeInZone(shape: Shape, zone: ZoneItem) = desk.contact.let { contact ->
        val at = contact.at
        zone.shape(layer)?.let { desk.between(shape, it, contact.distance, at) } ?: Place(at)
    }

    /** Whether a shape of a net tie touches a pad that the tie joins to the zone. */
    private fun isTiedTo(item: PlacedItem, zone: ZoneItem): Boolean {
        val footprint = item.parent?.takeIf { it.item.isNetTie && zone.net != 0 } ?: return false
        val groups = footprint.item.tieGroups()
        val tied = footprint.pads.filter { it.net == zone.net }.map { groups[it.item.number] to it }
        val shape = item.shape(layer) ?: return false
        return footprint.pads.any { pad ->
            val group = groups[pad.item.number]
            layer in pad.layers && tied.any { (own, one) -> one === pad || (own != null && own == group) } &&
                pad.box.intersects(item.box) && pad.shape(layer).collides(shape)
        }
    }

    /** The field about a knocked out text is of the net of the first zone that it touches. */
    private fun ofKnockout(text: PlacedItem, zone: ZoneItem) {
        val shape = text.shape(layer) ?: return
        val contact = desk.contact
        var net: Int? = null
        var first: ItemKey? = null
        scope.view.forEach(layer, text.box) { near ->
            val isEarlier = near is ZoneItem && near.item.rule == null && first.let { it == null || near.key < it }
            if (isEarlier && scope.fill(near, layer)?.meets(shape) == true) {
                net = near.net
                first = near.key
            }
        }
        if (net == zone.net) return
        val verdict = desk.verdict(ConstraintKind.CLEARANCE, text, zone, layer)
        if (verdict.isIgnored || verdict.floor < 0) return
        val fill = scope.fill(zone, layer) ?: return
        if (!fill.collides(shape, max(0, verdict.floor - Desk.EPSILON), contact)) return
        val own = net
        if (contact.distance == 0 && own != null) {
            reportShort(Place(contact.at), text, zone, own)
        } else {
            reportNear(verdict, contact.distance, placeInZone(shape, zone), text, zone)
        }
    }

    private fun ofZones(a: ZoneItem, b: ZoneItem) {
        val isTeardrop = a.item.teardrop != null || b.item.teardrop != null
        if (a.net == b.net && (a.net != Nets.NONE || !isTeardrop)) return
        val fillA = scope.fill(a, layer) ?: return
        val fillB = scope.fill(b, layer) ?: return
        val verdict = desk.verdict(ConstraintKind.CLEARANCE, a, b, layer)
        if (verdict.isIgnored || verdict.floor <= 0) return
        val contact = desk.contact
        val isSmaller = fillA.area.cornerCount <= fillB.area.cornerCount
        val (small, large) = if (isSmaller) fillA to fillB else fillB to fillA
        if (!large.collides(small, if (isTeardrop) max(0, verdict.floor - Desk.EPSILON) else verdict.floor, contact)) return
        val place = desk.between(small.area, large.area, contact.distance, contact.at)
        val isDropFirst = a.item.teardrop != null || b.item.teardrop == null
        reportNear(verdict, contact.distance, place, if (isDropFirst) a else b, if (isDropFirst) b else a)
    }
}

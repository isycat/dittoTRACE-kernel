package dittotrace.board.checks

import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Verdict
import dittotrace.board.view.Courtyard
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.OutlineFault
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.geometry.collides
import dittotrace.model.Layer
import dittotrace.model.LayerSet

/** Whether each footprint has a courtyard, with nothing of others in it. */
internal object CourtyardCheck : WatchfulCheck() {
    private enum class Side(val layer: Layer, val copper: Layer) {
        FRONT(Layer.FRONT_COURTYARD, Layer.FRONT_COPPER),
        BACK(Layer.BACK_COURTYARD, Layer.BACK_COPPER),
    }

    private val LAYERS = LayerSet.of(Side.entries.map { it.layer })

    override val finds = listOf(
        BoardCheck.COURTYARDS_OVERLAP,
        BoardCheck.MISSING_COURTYARD,
        BoardCheck.MALFORMED_COURTYARD,
        BoardCheck.PLATED_HOLE_IN_COURTYARD,
        BoardCheck.BARE_HOLE_IN_COURTYARD,
    )
    override val kinds = listOf(ConstraintKind.COURTYARD_CLEARANCE)

    override fun reach(scope: CheckScope): Int = scope.reach(ConstraintKind.COURTYARD_CLEARANCE)

    override fun watches(item: PlacedItem): Boolean = item is FootprintItem

    override fun layersTouched(item: PlacedItem, scope: CheckScope): LayerSet = if (item is FootprintItem) LAYERS else LayerSet.NONE

    private fun FootprintItem.courtyard(side: Side): Courtyard = if (side == Side.FRONT) form.frontCourtyard else form.backCourtyard

    override fun check(item: PlacedItem, desk: Desk) {
        if (item !is FootprintItem) return
        val faults = Side.entries.flatMap { item.courtyard(it).faults }
        for (fault in faults) {
            val detail = if (fault.kind == OutlineFault.Kind.NOT_CLOSED) "not a closed shape" else "self-intersecting"
            desk.report(BoardCheck.MALFORMED_COURTYARD, listOf(item), Place(fault.at), detail = detail)
        }
        val isBare = Side.entries.all { item.courtyard(it).area.polygons.isEmpty() }
        if (faults.isEmpty() && isBare && Footprint.Attribute.WITHOUT_COURTYARD !in item.item.attributes) {
            desk.report(BoardCheck.MISSING_COURTYARD, listOf(item), Place(item.place))
        }
        if (!isBare) checkOthers(item, desk)
        if (desk.isPartial) checkHoles(item, desk)
    }

    /** Looks for holes of [item] in the courtyards of others that are not looked at themselves. */
    private fun checkHoles(item: FootprintItem, desk: Desk) {
        for (pad in item.pads) {
            val hole = pad.hole ?: continue
            for (side in Side.entries) {
                desk.scope.view.forEachFootprint(side.layer, hole.box) { other ->
                    if (other !== item && desk.isKept(other)) checkHole(pad, other, side, desk)
                }
            }
        }
    }

    private fun checkOthers(item: FootprintItem, desk: Desk) {
        for (side in Side.entries) {
            val area = item.courtyard(side).area
            if (area.polygons.isEmpty()) continue
            desk.scope.view.forEachFootprint(side.layer, area.box.inflated(reach(desk.scope))) { other ->
                if (other !== item && desk.isMine(other)) checkOverlap(item, other, side, desk)
            }
            desk.scope.view.forEachDrilled(area.box) { if (it is PadItem && it.parent !== item) checkHole(it, item, side, desk) }
        }
    }

    private fun checkOverlap(one: FootprintItem, two: FootprintItem, side: Side, desk: Desk) {
        val (a, b) = if (one.item.id <= two.item.id) one to two else two to one
        val areaA = a.courtyard(side).area
        val areaB = b.courtyard(side).area
        if (areaB.polygons.isEmpty() || areaA.polygons.isEmpty()) return
        val verdict = desk.verdict(ConstraintKind.COURTYARD_CLEARANCE, a, b, side.copper)
        val contact = desk.contact
        if (!verdict.isAsking || !areaA.collides(areaB, verdict.floor, contact)) return
        val detail = if (verdict.floor > 0) verdict.broken("clearance", verdict.floor, contact.distance) else ""
        val place = desk.between(areaA, areaB, contact.distance, contact.at)
        desk.report(BoardCheck.COURTYARDS_OVERLAP, listOf(a, b), place, side.layer, detail, verdict.rule)
    }

    private val Verdict.isAsking: Boolean get() = !isIgnored && floor >= 0

    private fun checkHole(pad: PadItem, item: FootprintItem, side: Side, desk: Desk) {
        val check = when {
            pad.item.role == Pad.Role.HEAT_SINK -> return
            pad.item.kind == Pad.Kind.PLATED_HOLE -> BoardCheck.PLATED_HOLE_IN_COURTYARD
            pad.item.kind == Pad.Kind.HOLE -> BoardCheck.BARE_HOLE_IN_COURTYARD
            else -> return
        }
        val hole = pad.hole
        val parent = pad.parent
        if (!desk.wants(check) || hole == null || parent == null) return
        fun isIn(side: Side): Boolean = item.courtyard(side).area.let { it.polygons.isNotEmpty() && it.collides(hole, 0) } &&
            (
                desk.verdict(ConstraintKind.COURTYARD_CLEARANCE, item, parent, side.copper).isAsking ||
                    desk.verdict(ConstraintKind.COURTYARD_CLEARANCE, parent, item, side.copper).isAsking
                )
        // Where the hole is in both courtyards, that of the front is enough.
        if (isIn(side) && (side == Side.FRONT || !isIn(Side.FRONT))) desk.report(check, listOf(pad, item), Place(pad.place), side.layer)
    }
}

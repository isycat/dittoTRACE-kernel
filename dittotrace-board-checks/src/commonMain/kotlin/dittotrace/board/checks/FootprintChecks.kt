package dittotrace.board.checks

import dittotrace.board.CURVE_ERROR
import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.padNumbers
import dittotrace.board.rules.tieGroups
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ZoneItem
import dittotrace.drawing.addTo
import dittotrace.drawing.covers
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Segment
import dittotrace.geometry.SimplePolygon
import dittotrace.geometry.collides
import dittotrace.geometry.nearestPoint
import dittotrace.geometry.simplify
import dittotrace.model.Layer
import dittotrace.model.LayerSet

/** Footprints that say they are of another kind than their pads are, or that are scaled with their pads. */
internal object FootprintCheck : ItemCheck() {
    override val finds = listOf(BoardCheck.FOOTPRINT_TYPE_MISMATCH, BoardCheck.SCALED_FOOTPRINT)

    private val ROLES_THAT_DO_NOT_COUNT = setOf(
        Pad.Role.GLOBAL_FIDUCIAL,
        Pad.Role.LOCAL_FIDUCIAL,
        Pad.Role.HEAT_SINK,
        Pad.Role.CASTELLATED,
        Pad.Role.MECHANICAL,
    )

    override fun check(item: PlacedItem, desk: Desk) {
        if (item !is FootprintItem) return
        val footprint = item.item
        val layer = footprint.layer
        val said = footprint.mounting
        val likely = likelyMounting(footprint)
        if (said != null && likely != null && said != likely) {
            val detail = "expected '${likely.title}'; actual '${said.title}'"
            desk.report(BoardCheck.FOOTPRINT_TYPE_MISMATCH, listOf(item), Place(footprint.at), layer, detail)
        }
        if (!footprint.transform.hasUnitScale && footprint.pads.isNotEmpty()) {
            desk.report(BoardCheck.SCALED_FOOTPRINT, listOf(item), Place(footprint.at), layer)
        }
    }

    private val Footprint.Mounting.title: String get() = when (this) {
        Footprint.Mounting.THROUGH_HOLE -> "Through hole"
        Footprint.Mounting.SURFACE -> "SMD"
    }

    /** What the pads look like: a part with any hole goes through the board. */
    private fun likelyMounting(footprint: Footprint): Footprint.Mounting? {
        val pads = footprint.pads.filter { it.role !in ROLES_THAT_DO_NOT_COUNT }
        return when {
            pads.any { it.kind == Pad.Kind.PLATED_HOLE } -> Footprint.Mounting.THROUGH_HOLE
            pads.any { it.kind == Pad.Kind.SURFACE && !it.layers.copper.isEmpty() } -> Footprint.Mounting.SURFACE
            else -> null
        }
    }
}

/** Net ties that join more pads than they say, or that say what cannot be. */
internal object NetTieCheck : ItemCheck() {
    override val finds = listOf(BoardCheck.SHORT, BoardCheck.FOOTPRINT)

    override fun check(item: PlacedItem, desk: Desk) {
        if (item !is FootprintItem || !item.item.isNetTie) return
        checkGroups(item, desk)
        val groups = item.item.tieGroups()
        val copper = item.parts.filter { it !is PadItem && !it.layers.copper.isEmpty() && (it as? ZoneItem)?.item?.rule == null }
        for (layer in item.parts.fold(LayerSet.NONE) { all, part ->
            all or part.layers.copper
        }) {
            checkCopper(item, copper, groups, layer, desk)
        }
    }

    private fun checkCopper(tie: FootprintItem, copper: List<PlacedItem>, groups: Map<String, Int>, layer: Layer, desk: Desk) {
        val area = PolygonSet()
        for (part in copper) if (layer in part.layers) part.addTo(area, layer, 0, CURVE_ERROR, ErrorSide.OUTSIDE)
        if (area.polygons.isEmpty()) return
        area.simplify()
        for (polygon in area.polygons) {
            val shape = SimplePolygon(polygon.outline)
            val pads = tie.pads.filter { layer in it.layers && it.shape(layer).collides(shape) }
            val first = pads.firstOrNull() ?: continue
            val group = groups[first.item.number]
            for (pad in pads.drop(1)) {
                if (group != null && groups[pad.item.number] == group) continue
                val at = polygon.outline.nearestPoint(Segment(first.place, pad.place).center)
                val bridge = copper.find { it.covers(at, 1) }
                desk.report(BoardCheck.SHORT, listOfNotNull(bridge, first, pad), Place(at), tie.item.layer)
            }
        }
    }

    private fun checkGroups(tie: FootprintItem, desk: Desk) {
        val known = tie.item.pads.mapTo(HashSet()) { it.number }
        val groupOf = HashMap<String, Int>()
        val told = HashSet<String>()
        fun say(detail: String) = desk.report(BoardCheck.FOOTPRINT, listOf(tie), Place(tie.item.at), tie.item.layer, detail)
        tie.item.netTies.forEachIndexed { i, text ->
            for (number in padNumbers(text)) {
                if (number !in known) {
                    if (told.add(number)) say("net-tie pad group contains unknown pad number $number")
                } else if (groupOf.getOrPut(number) { i } != i && told.add(number)) {
                    say("pad $number appears in more than one net-tie pad group")
                }
            }
        }
    }
}

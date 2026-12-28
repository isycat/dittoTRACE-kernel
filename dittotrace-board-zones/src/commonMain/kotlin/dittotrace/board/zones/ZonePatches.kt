package dittotrace.board.zones

import dittotrace.board.Board
import dittotrace.board.Zone
import dittotrace.board.ZoneFill
import dittotrace.board.ZoneStyle
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.Box
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.fracture
import dittotrace.geometry.intersect
import dittotrace.geometry.simplify
import dittotrace.geometry.subtract
import dittotrace.geometry.unite
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import dittotrace.work.StopSign
import dittotrace.work.mapInParallel

/** A place on some [layers] where something was put or taken away. */
class ChangedPlace(val box: Box, val layers: LayerSet)

/**
 * Fills zones anew only near what changed on the board of [book], and leaves their fills elsewhere as they were. That is much quicker than
 * a [ZoneFiller] where little changed, and nearly the same: pieces that join nothing any more stay, and those that were taken away before
 * do not come back. So it is for work that goes on, and a whole fill is for its end.
 */
class ZonePatches(private val book: RuleBook, private val stop: StopSign = StopSign.NEVER) {
    /** Where fills are made anew on a layer: the [core] is what is taken from them, and [seam] a little more, so that no gap is left. */
    private class Renewal(val core: PolygonSet, val seam: PolygonSet, val window: PolygonSet)

    /** Part of the fill of [zone] on [layer], as the [stand] on the board that only has such parts of zones. */
    private class Patch(val zone: ZoneItem, val layer: Layer, val stand: Zone)

    private val widest = widestClearance(book)

    /** The board with the zones of its own filled anew near [places], or null where that takes a whole fill. */
    fun fill(places: List<ChangedPlace>): Board? {
        val zones = book.facts.zones.filter { zone -> zone.parent == null && !zone.isRuleArea && zone.hasArea }
        val near = zones.filter { zone -> places.any { isNear(it, zone) } }
        if (near.isEmpty()) return book.facts.board
        val renewals = if (near.all(::isPlain)) renewals(places, zones) else emptyMap()
        val most = MOST_SHARE * zones.maxOf { it.box.area }
        return if (renewals.isEmpty() || renewals.values.any { it.core.area > most }) null else renewed(zones, renewals)
    }

    private fun isNear(place: ChangedPlace, zone: ZoneItem): Boolean =
        place.layers.intersects(zone.layers) && zone.box.intersects(place.box.inflated(widest + SPARE))

    /** Whether the fill of [zone] near a place depends on nothing far away. */
    private fun isPlain(zone: ZoneItem): Boolean =
        !zone.isTeardrop && zone.item.run { isOnCopper && isFilled && style.mode == ZoneStyle.Mode.SOLID }

    private fun renewals(places: List<ChangedPlace>, zones: List<ZoneItem>): Map<Layer, Renewal> {
        val layers = LayerSet.ALL_COPPER.filter { layer -> zones.any { layer in it.layers } }
        val reach = widest + SPARE
        val margin = margin(zones)
        val made = mapInParallel(layers.size) { i ->
            Renewal(about(places, layers[i], reach), about(places, layers[i], reach + SEAM), about(places, layers[i], reach + margin))
        }
        return layers.zip(made).toMap()
    }

    private fun renewed(zones: List<ZoneItem>, known: Map<Layer, Renewal>): Board {
        val fills = filled(zones, patches(zones, known.mapValues { it.value.window }))
        val news = mapInParallel(fills.size) { i ->
            val (place, parts) = fills[i]
            place to patched(place, known.getValue(place.second), parts)
        }
        return book.facts.board.edited {
            for ((zone, ofZone) in news.groupBy { it.first.first }) {
                val all = zone.item.fills + ofZone.associate { (place, fill) ->
                    place.second to (zone.item.fills[place.second]?.next(fill, emptySet()) ?: ZoneFill(fill))
                }
                set(zone.key.handle, zone.item.copy(fills = all))
            }
        }
    }

    /** How far the edge of a window can be felt in the fill: a zone can lose a strip there, and others then come nearer. */
    private fun margin(zones: List<ZoneItem>): Int = zones.maxOf { zone ->
        zone.item.style.let { it.minWidth + maxOf(it.thermalGap + it.spokeWidth, it.cornerRadius) }
    } + widest + SPARE

    private fun about(places: List<ChangedPlace>, layer: Layer, reach: Int): PolygonSet {
        val all = PolygonSet()
        for (place in places) if (layer in place.layers) all.add(PolygonSet(place.box.inflated(reach)))
        return all.also { it.simplify() }
    }

    /** The parts of [zones] that are in the [windows] of their layers. */
    private fun patches(zones: List<ZoneItem>, windows: Map<Layer, PolygonSet>): List<Patch> {
        val wanted = zones.flatMap { zone -> zone.layers.filter { windows[it]?.isNotEmpty() == true }.map { zone to it } }
        val parts = mapInParallel(wanted.size) { i ->
            wanted[i].let { (zone, layer) -> windows.getValue(layer).copy().also { it.intersect(zone.outline) }.polygons }
        }
        var number = 0L
        return wanted.zip(parts).flatMap { (place, polygons) ->
            val (zone, layer) = place
            polygons.map { polygon ->
                // Zones of the same priority go by their ids, so those of the parts are in the same order.
                val id = Uuid(zone.item.id.high, number++)
                val style = zone.item.style.copy(islands = ZoneStyle.Islands.KEEP)
                Patch(
                    zone,
                    layer,
                    zone.item.copy(id = id, outline = polygon, layers = LayerSet.of(layer), style = style, fills = emptyMap()),
                )
            }
        }
    }

    /** The fills of [patches] on a board that has them in place of [zones], for each zone and layer. */
    private fun filled(zones: List<ZoneItem>, patches: List<Patch>): List<Pair<Pair<ZoneItem, Layer>, PolygonSet>> {
        val numbers = IntArray(patches.size)
        val bare = book.facts.board.edited {
            zones.forEach { remove(it.key.handle) }
            patches.forEachIndexed { i, patch -> numbers[i] = add(patch.stand) }
        }
        val items = ZoneFiller(book.after(bare), stop).fill().board.items
        val parts = LinkedHashMap<Pair<ZoneItem, Layer>, PolygonSet>()
        patches.forEachIndexed { i, patch ->
            val fill = (items[numbers[i]] as Zone).fills[patch.layer]?.polygons
            parts.getOrPut(patch.zone to patch.layer) { PolygonSet() }.let { if (fill != null) it.add(fill) }
        }
        return parts.toList()
    }

    /** The fill of [place] with [parts] in place of what it was where it is made anew. */
    private fun patched(place: Pair<ZoneItem, Layer>, renewal: Renewal, parts: PolygonSet): PolygonSet {
        val (zone, layer) = place
        val fill = zone.item.fills[layer]?.polygons?.copy() ?: PolygonSet()
        fill.subtract(renewal.core)
        parts.intersect(renewal.seam)
        fill.unite(parts)
        fill.fracture()
        return fill
    }

    private companion object {
        /** What is added to how far things are felt, in nanometres. */
        const val SPARE = 300_000
        const val SEAM = 20_000

        /** The share of the largest zone that changed from which on a whole fill is as quick. */
        const val MOST_SHARE = 0.4
    }
}

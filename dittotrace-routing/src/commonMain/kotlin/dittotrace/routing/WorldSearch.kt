package dittotrace.routing

import dittotrace.board.view.PlacedItem
import dittotrace.geometry.Box
import dittotrace.geometry.Point

private fun World.itemAt(slot: Int): RoutedItem? = if (slot < firstSlot) root.own[slot] else own[slot - firstSlot]

/** Calls [action] for all that may be within [largestClearance] of [box] on [layers], until it gives false. */
internal inline fun World.near(box: Box, layers: LayerRange, action: (RoutedItem) -> Boolean) {
    val around = box.inflated(largestClearance)
    for (index in trees.indices) {
        if (index != World.SPANNING && index - 1 !in layers) continue
        val isOpen = trees[index].all(around) { slot ->
            val item = itemAt(slot)
            item == null || !item.layers.overlaps(layers) || action(item)
        }
        if (!isOpen) return
    }
}

/** What is at [p], by its shape alone. */
fun World.at(p: Point): List<RoutedItem> {
    val found = ArrayList<RoutedItem>()
    near(Box(p.x, p.y, p.x, p.y), LayerRange.ALL) { item ->
        if (item.shape(-1)?.collides(p) == true) found += item
        val hole = item.hole
        if (hole != null && hole.shape(-1).collides(p)) found += hole
        true
    }
    return found
}

/** The joints in [box] on [layers] where something of [kinds] is. */
fun World.joints(box: Box, layers: LayerRange = LayerRange.ALL, kinds: Int = Kinds.ANY): List<Joint> {
    val found = ArrayList<Joint>()
    val seen = HashSet<Point>()
    near(box, layers) { item ->
        for (i in 0 until item.anchorCount) {
            val at = item.anchor(i)
            if (at !in box || !seen.add(at)) continue
            jointsAt(at)?.filterTo(found) { it.layers.overlaps(layers) && it.count(kinds) > 0 }
        }
        true
    }
    return found
}

fun World.itemsOfNet(net: Int, kinds: Int = Kinds.ANY): List<RoutedItem> {
    val found = ArrayList<RoutedItem>()
    fun offer(item: RoutedItem) {
        if (item.isRoutable && item.isOf(kinds)) found += item
    }
    if (!isRoot) for (item in own) if (item != null && item.net == net) offer(item)
    root.byNet[net]?.forEach { if (it !in gone) offer(it) }
    return found
}

/** The things of the root that stand for [item]. */
fun World.itemsOf(item: PlacedItem): List<RoutedItem> {
    val map = root.byParent ?: HashMap<PlacedItem, MutableList<RoutedItem>>().also { made ->
        for (it in root.own) it?.parent?.let { parent -> made.getOrPut(parent) { ArrayList() } += it }
        root.byParent = made
    }
    return map[item].orEmpty()
}

fun World.via(handle: ViaHandle): RoutedVia? = joint(handle.at, handle.layers.start, handle.net)?.links?.firstNotNullOfOrNull {
    if (it is RoutedVia && it.net == handle.net && it.layers.overlaps(handle.layers)) it else null
}

fun World.isGone(item: RoutedItem): Boolean = item in gone

/** Whether [at] is where castellated holes open the edge. */
internal fun World.opensEdge(at: Point): Boolean = root.edgeOpenings.any { it.collides(at) }

internal fun World.boxOf(item: RoutedItem): Box {
    var box = Box.EMPTY
    if (item is RoutedVia) {
        for (layer in item.form.shapeLayers) box = box.merged(item.shape(layer).box)
    } else {
        box = item.shape(item.layers.start)?.box ?: box
    }
    return item.hole?.let { box.merged(it.shape(0).box) } ?: box
}

fun World.joint(at: Point, line: Line): Joint? = joint(at, line.layers.start, line.net)

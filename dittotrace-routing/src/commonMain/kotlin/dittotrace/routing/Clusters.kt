package dittotrace.routing

import dittotrace.geometry.Point

/** Things that are too close to each other for a track to pass between them. */
class Cluster(
    val items: List<RoutedItem>,
    /** Whether there were too many to list. */
    val isCut: Boolean = false,
)

/**
 * All that is closer to [start], or to others of the cluster, than [clearance], or than the rules want where that is null.
 * The cluster ends where it would become [mostGrowth] times as large as [start], and at [mostItems].
 */
fun World.clusterAround(
    start: RoutedItem,
    layer: Int,
    mostGrowth: Double? = null,
    leftOutNet: Int = NoNet.NEVER,
    clearance: Int? = 0,
    mostItems: Int = Int.MAX_VALUE,
    overridesExempt: Boolean = false,
): Cluster {
    val search = ObstacleSearch(
        ignoresOwnNet = false,
        clearance = clearance?.let { fixed -> { _, _ -> fixed } },
        overridesExempt = overridesExempt,
    )
    val items = LinkedHashSet<RoutedItem>()
    // Things that are only in the cluster through others the rules let touch them, and so do not bring in more.
    val leaves = HashSet<RoutedItem>()
    val pending = ArrayDeque<RoutedItem>()
    pending += start
    var box = if (mostGrowth == null) null else start.shape(layer)?.box
    val firstArea = box?.area ?: 0L
    while (pending.isNotEmpty()) {
        val top = pending.removeFirst()
        items += top
        val near = findObstacles(top, search).map { it.item }.filter { mostGrowth != null || it !in items || it in leaves }
        for (item in near.sortedWith(clusterOrder(layer))) {
            if (item.net != top.net && item is RoutedSegment && top is RoutedSegment) continue
            if (leftOutNet != NoNet.NEVER && item.net == leftOutNet) continue
            if (mostGrowth != null) {
                val isTrack = item is LinkedItem && item.isOf(Kinds.TRACK) && layer in item.layers
                val shape = if (isTrack) lineOf(item as LinkedItem).path else item.shape(layer)
                box = shape?.box?.let { box?.merged(it) ?: it } ?: box
                if ((box?.area ?: 0L).toDouble() / (firstArea + 1).toDouble() > mostGrowth) break
            }
            if (layer !in item.layers || item.marks and Marks.HEAD != 0) continue
            val isLeaf = overridesExempt && rules.clearance(top, item, true) <= 0
            if (items.add(item)) {
                if (isLeaf) leaves += item else pending += item
                if (items.size > mostItems) return Cluster(items.toList(), isCut = true)
            } else if (!isLeaf && leaves.remove(item)) {
                pending += item
            }
        }
    }
    return Cluster(items.toList())
}

/** An order that does not depend on how the things came into the world. */
private fun clusterOrder(layer: Int): Comparator<RoutedItem> = compareBy<RoutedItem> { it.kind }
    .thenBy { it.layers.start }
    .thenBy { it.layers.end }
    .thenBy { it.net }
    .thenComparator { a, b ->
        compareValuesBy(a.shape(layer)?.box, b.shape(layer)?.box, { it?.left }, { it?.top }, { it?.width }, { it?.height })
    }
    .thenComparator(::compareAnchors)

private fun compareAnchors(a: RoutedItem, b: RoutedItem): Int {
    if (a.anchorCount != b.anchorCount) return a.anchorCount.compareTo(b.anchorCount)
    for (i in 0 until a.anchorCount) {
        val order = compareValues<Point>(a.anchor(i), b.anchor(i))
        if (order != 0) return order
    }
    return compareValues(a.parent?.item?.id, b.parent?.item?.id)
}

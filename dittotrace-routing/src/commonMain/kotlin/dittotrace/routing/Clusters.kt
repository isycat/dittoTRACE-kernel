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
    val fixed: ((RoutedItem, RoutedItem) -> Int)? = if (clearance == null) null else { _, _ -> clearance }
    val search = ObstacleSearch(ignoresOwnNet = false, clearance = fixed, overridesExempt = overridesExempt)
    val items = LinkedHashSet<RoutedItem>()
    // Things that are only in the cluster through others the rules let touch them, and so do not bring in more.
    val leaves = HashSet<RoutedItem>()
    val pending = ArrayDeque<RoutedItem>()
    pending += start
    val growth = mostGrowth?.let { ClusterGrowth(this, layer, start, it) }
    while (pending.isNotEmpty()) {
        val top = pending.removeFirst()
        items += top
        val near = findObstacles(top, search).map { it.item }
        val open = if (growth != null) near else near.filter { it !in items || it in leaves }
        for (item in open.joiningTo(top, layer, leftOutNet, growth)) {
            val isLeaf = overridesExempt && rules.clearance(top, item, true) <= 0
            val isNew = items.add(item)
            if (isLeaf && isNew) leaves += item
            if (!isLeaf && (isNew || leaves.remove(item))) pending += item
            if (items.size > mostItems) return Cluster(items.toList(), isCut = true)
        }
    }
    return Cluster(items.toList())
}

/** Those of these not of [leftOutNet] that become part of the cluster of [top] on [layer], as long as [growth] allows more. */
private fun List<RoutedItem>.joiningTo(top: RoutedItem, layer: Int, leftOutNet: Int, growth: ClusterGrowth?): List<RoutedItem> =
    filter { it.net == top.net || it !is RoutedSegment || top !is RoutedSegment }
        .filter { leftOutNet == NoNet.NEVER || it.net != leftOutNet }
        .sortedWith(clusterOrder(layer))
        .takeWhile { growth == null || growth.allows(it) }
        .filter { layer in it.layers && it.marks and Marks.HEAD == 0 }

/** Watches that the box around a cluster grows to no more than [most] times that of the first item. */
private class ClusterGrowth(private val world: World, private val layer: Int, start: RoutedItem, private val most: Double) {
    private var box = start.shape(layer)?.box
    private val firstArea = box?.area ?: 0L

    /** Whether there is still room with the line of [item] in the box. */
    fun allows(item: RoutedItem): Boolean {
        val isTrack = item is LinkedItem && item.isOf(Kinds.TRACK) && layer in item.layers
        val shape = if (isTrack) world.lineOf(item).path else item.shape(layer)
        box = shape?.box?.let { box?.merged(it) ?: it } ?: box
        return (box?.area ?: 0L).toDouble() / (firstArea + 1).toDouble() <= most
    }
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

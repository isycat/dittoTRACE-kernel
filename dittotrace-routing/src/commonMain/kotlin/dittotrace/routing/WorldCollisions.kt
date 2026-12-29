package dittotrace.routing

import dittotrace.geometry.Contact
import dittotrace.geometry.CornerMode
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.add
import dittotrace.geometry.collides
import dittotrace.geometry.corners
import dittotrace.geometry.lengthTo

/** How far apart the rules, or [search], want [a] and [b]. */
fun World.clearance(a: RoutedItem, b: RoutedItem, search: ObstacleSearch = ObstacleSearch.ALL): Int {
    if (a.isVirtual || b.isVirtual) return 0
    val byRule = rules.clearance(a, b, search.isLenient)
    val override = search.clearance ?: return byRule
    if (byRule <= 0 && !search.overridesExempt) return byRule
    val other = override(a, b)
    return if (other < 0) byRule else other
}

/** Whether the holes of the two do not count for each other: those of one thing, or of two vias that are the same. */
private fun ignoresHoles(item: RoutedItem, head: RoutedItem): Boolean {
    val owner = (item as? Hole)?.owner
    val headOwner = (head as? Hole)?.owner
    return when {
        item is Hole && head is Hole -> owner != null && headOwner != null && (owner === headOwner || areTwins(owner, headOwner))
        item is Hole -> owner === head
        else -> head is Hole && headOwner === item
    }
}

/** Whether both are vias that are alike in one place. */
private fun areTwins(a: RoutedItem, b: RoutedItem): Boolean =
    a is RoutedVia && b is RoutedVia && a.at == b.at && a.hasStackOf(b) && a.net == b.net && a.drill == b.drill

/** Whether [item] is in the way of [head]. All that is found goes to [found], or the first ends the search where that is null. */
internal fun World.isInWay(item: RoutedItem, head: RoutedItem, layer: Int, search: ObstacleSearch, found: Obstacles?): Boolean {
    if (item === head || ignoresHoles(item, head)) return false
    val isAny = isPartInWay(item, head, layer, search, found)
    if (!item.layers.overlaps(head.layers)) return false

    val clearance = neededClearance(item, head, search)
    if (clearance < 0) return isAny
    val hasShapes = item.shape(layer) != null && head.shape(layer) != null
    val isHit = hasShapes && isWithin(item, head, layer, clearance, search.hullTolerance)
    if (isHit) found?.add(head, item, clearance)
    return isHit || (isAny && hasShapes)
}

/** Whether a via or hole of one of the two is in the way of the other, or the other way round. */
private fun World.isPartInWay(item: RoutedItem, head: RoutedItem, layer: Int, search: ObstacleSearch, found: Obstacles?): Boolean {
    var isAny = false
    val itemVia = (item as? Line)?.via
    if (itemVia != null) isAny = isInWay(itemVia, head, layer, search, found)
    val headVia = (head as? Line)?.via
    if (headVia != null) isAny = isInWay(headVia, item, layer, search, found) || isAny
    val headHole = head.hole
    if (headHole != null && !ignoresHoles(item, headHole)) {
        val isAsked = item is Hole || item.net != headHole.net || rules.hasPhysicalRules
        if (isAsked) isAny = isInWay(item, headHole, layer, search, found) || isAny
    }
    val itemHole = item.hole
    if (itemHole != null && !ignoresHoles(itemHole, head)) isAny = isInWay(itemHole, head, layer, search, found) || isAny
    return isAny
}

/** Half the width of a line, whose shape has none. */
private fun halfWidth(item: RoutedItem): Int = if (item is Line) item.width / 2 else 0

/** Whether the shapes of the two are nearer than [clearance], and not where an opening or a net tie allows that. */
private fun World.isWithin(item: RoutedItem, head: RoutedItem, layer: Int, clearance: Int, hullTolerance: Int): Boolean {
    val shape = checkNotNull(item.shape(layer))
    val headShape = checkNotNull(head.shape(layer))
    val halfWidths = halfWidth(item) + halfWidth(head)
    val isAtOpening = (item is Solid && item.isEdge) || (item is Hole && item.isUnplatedSlot)
    val isTied = rules.isInNetTie(item)
    if (isAtOpening || isTied) {
        val contact = Contact()
        return headShape.collides(shape, clearance + halfWidths - 1, contact) && !(isAtOpening && opensEdge(contact.at)) &&
            !(isTied && rules.isAllowedByNetTie(head, contact.at, item))
    }
    val areSegments = hullTolerance > 0 && item is RoutedSegment && head is RoutedSegment
    val isExact = areSegments && hasExactHull(shape as ThickSegment, clearance)
    val reach = if (isExact) maxOf(0, clearance - hullTolerance + 1) else clearance
    return headShape.collides(shape, reach + halfWidths - 1)
}

private fun mayJoin(item: RoutedItem, head: RoutedItem): Boolean =
    (item.net == head.net && head.net != NoNet.NEVER) || item.isFreePad || head.isFreePad

/** The clearance that counts between the two, or -1 where they may touch. */
internal fun World.neededClearance(item: RoutedItem, head: RoutedItem, search: ObstacleSearch): Int {
    val ignoresOwnNet = search.ignoresOwnNet && !(item is Hole && head is Hole) && !rules.hasPhysicalRules
    if (ignoresOwnNet && mayJoin(item, head)) return -1
    return when (rules.keepout(item, head).let { if (it == Keepout.NONE) rules.keepout(head, item) else it }) {
        Keepout.FORBIDS -> 0
        Keepout.ALLOWS -> -1
        Keepout.NONE -> if (rules.hasCopper(item, head.layers) && rules.hasCopper(head, item.layers)) clearance(item, head, search) else -1
    }
}

/** Finds all that is in the way of [head] into [found]. */
fun World.findObstacles(head: RoutedItem, search: ObstacleSearch = ObstacleSearch.ALL, found: Obstacles = Obstacles()): Obstacles {
    if (head.isVirtual) return found
    found.startSearch()
    val box = boxOf(head)
    near(box, head.layers) { candidate ->
        val item = countedPart(candidate, head, search)
        if (item != null) {
            if (item.hasShapePerLayer || head.hasShapePerLayer) {
                val shared = item.layers.intersection(head.layers)
                for (layer in shared.start..shared.end) isInWay(item, head, layer, search, found)
            } else {
                isInWay(item, head, maxOf(item.layers.start, head.layers.start), search, found)
            }
        }
        search.limit <= 0 || found.size < search.limit
    }
    return found
}

/** [candidate], or its hole alone, or null where [search] wants neither. */
private fun countedPart(candidate: RoutedItem, head: RoutedItem, search: ObstacleSearch): RoutedItem? {
    fun counts(item: RoutedItem) = item.isOf(search.kinds) && item !== head && search.filter?.invoke(item, head) != false
    return if (counts(candidate)) candidate else candidate.hole?.takeIf(::counts)
}

/** The first thing found in the way of [head]. The pieces of a line are asked about one after the other, its via last. */
fun World.firstObstacle(head: RoutedItem, search: ObstacleSearch): Obstacle? {
    if (head !is Line) return findObstacles(head, search).firstOrNull()
    for (i in 0 until head.path.segmentCount) {
        findObstacles(RoutedSegment.of(head, head.path.segment(i)), search).firstOrNull()?.let { return it }
    }
    return head.via?.let { findObstacles(it, search).firstOrNull() }
}

fun World.firstObstacle(head: RoutedItem, kinds: Int = Kinds.ANY): Obstacle? = firstObstacle(head, ObstacleSearch.first(kinds))

/** The outline around [item] that the middle of a line keeps to. */
internal fun World.hull(item: RoutedItem, clearance: Int, layer: Int): Polyline =
    item.hull(clearance, layer, item !is RoutedVia || rules.hasCopper(item, LayerRange.of(layer)))

internal fun boxHull(hull: Polyline): Polyline {
    val box = hull.box
    return Polyline(closed = true).also { made -> for (corner in box.corners()) made.add(corner) }
}

/** The obstacle that [line] meets first on its way. */
fun World.nearestObstacle(line: Line, search: ObstacleSearch = ObstacleSearch.ALL): Obstacle? {
    val path = line.path
    val obstacles = Obstacles()
    for (i in 0 until path.segmentCount) findObstacles(RoutedSegment.of(line, path.segment(i)), search, obstacles)
    val via = line.via
    if (via != null) findObstacles(via, search, obstacles)
    if (obstacles.isEmpty()) return null

    val layer = line.layers.start
    var least = Int.MAX_VALUE
    var place = Point.ZERO
    var nearest = obstacles[0]
    fun offer(obstacle: Obstacle, reach: Int) {
        val hull = hull(obstacle.item, reach, layer)
        for (crossing in hullCrossings(if (cornerMode.isSquare) boxHull(hull) else hull, path)) {
            val distance = path.lengthTo(crossing.at, crossing.theirs)
            if (distance >= least) continue
            least = distance
            place = crossing.at
            nearest = obstacle
        }
    }
    for (obstacle in obstacles) {
        offer(obstacle, clearance(obstacle.item, line, search) + line.width / 2)
        if (via != null) offer(obstacle, clearance(obstacle.item, via, search) + via.diameter(layer) / 2)
        if (least == 0) break
    }
    return Obstacle(nearest.head, nearest.item, nearest.clearance, place, least)
}

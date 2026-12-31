package dittotrace.routing

import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Pad
import dittotrace.board.shape
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.add
import dittotrace.model.Layer

/** What there is at [p]. */
fun Router.at(p: Point): List<RoutedItem> = current.at(p)

/** What there is within [reach] of [p]. */
fun Router.near(p: Point, reach: Int): List<RoutedItem> {
    val spot = RoutedSegment(Segment(p, p), 1, LayerRange.ALL, NoNet.NEVER)
    val search = ObstacleSearch(ignoresOwnNet = false, isLenient = false, clearance = { _, _ -> reach }, overridesExempt = true)
    return current.findObstacles(spot, search).map { it.item }.distinct()
}

/** What the pair under way could end at next to [p]: first the things right there, then the nearest track or pad of a pair. */
fun Router.pairTargets(p: Point, sizes: RouteSizes): List<RoutedItem> {
    val spot = RoutedSegment(Segment(p, p), sizes.pairGap + 2 * sizes.pairWidth, LayerRange.ALL, NoNet.NEVER)
    val near = current.findObstacles(spot, ObstacleSearch(ignoresOwnNet = false)).map { it.item }.distinct()
        .filter { rules.pairOf(it) != null && it.shape(it.layers.start) != null }
        .map { it to checkNotNull(it.shape(it.layers.start)).distanceTo(p) }
    val nearest = listOf(true, false).map { sign -> near.filter { rules.polarity(it.first.net) > 0 == sign }.minByOrNull { it.second } }
    val isBetween = nearest.all { it != null && it.second < sizes.pairGap }
    val best = if (isBetween) nearest.filterNotNull().minByOrNull { it.second } else null
    return (near.filter { it.second <= 0 }.map { it.first } + listOfNotNull(best?.first)).distinct()
}

/** Everything the router keeps clear of, told by what and where it is. */
internal fun Router.pieces(): List<String> = world.all.filter { !it.isVirtual }.map {
    "${it.kind} ${it.parent?.item?.id} ${it.net} ${it.layers} ${it.shape(it.layers.start)?.box} ${it.marks}"
}

/** What stands for [item], a pad, a track, a via or a drawing. */
fun Router.itemOf(item: PlacedItem): RoutedItem? = world.itemsOf(item).firstOrNull()

/** The sizes that a route has that starts at [at], perhaps on [item]. */
fun Router.sizes(choices: SizeChoices, item: RoutedItem?, layer: Layer, at: Point): RouteSizes =
    SizeFinder(world, rules, choices, item, numbers.number(layer), at).sizes()

/** Whether something at [at] can not be routed from. Something there that can goes before it. */
internal fun Router.refusal(at: Point, layer: Int): RouteRefusal? {
    if (settings.allowsViolations) return null
    var refusal: RouteRefusal? = null
    for (item in world.at(at)) {
        if (layer !in item.layers || (item as? Solid)?.isEdge == true) continue
        if (item.isRoutable) return null
        val parent = item.parent ?: continue
        refusal = when {
            (parent.item as? Pad)?.kind == Pad.Kind.HOLE -> RouteRefusal.UNPLATED_HOLE
            parent is ZoneItem -> RouteRefusal.KEEPOUT
            parent.item is BoardText || parent.item is BoardTextBox -> RouteRefusal.TEXT
            else -> refusal
        }
    }
    return refusal
}

internal fun Router.hasRoom(at: Point, item: RoutedItem?, layer: Int, sizes: RouteSizes): Boolean {
    val path = Polyline(listOf(at)).also { it.add(at, allowDuplicate = true) }
    return listOf(sizes.trackWidth, sizes.leastTrackWidth).any { width ->
        world.firstObstacle(Line(path, width, LayerRange.of(layer), item?.net ?: NoNet.NEVER)) == null
    }
}

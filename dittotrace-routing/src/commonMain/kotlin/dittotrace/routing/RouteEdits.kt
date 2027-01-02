package dittotrace.routing

import dittotrace.board.Board
import dittotrace.board.view.PlacedItem
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
import dittotrace.geometry.first
import dittotrace.geometry.isOnEdge
import dittotrace.geometry.last
import dittotrace.geometry.nearestPoint
import dittotrace.geometry.simplify
import dittotrace.geometry.splitBetween
import dittotrace.model.Layer

private fun Router.lineThrough(start: Point, end: Point, layer: Int, net: Int?, world: World): Line? =
    listOf(start, end).firstNotNullOfOrNull { p ->
        world.at(p).asSequence().filterIsInstance<LinkedItem>()
            .filter { it !is RoutedVia && layer in it.layers && (net == null || it.net == net) }
            .map { world.lineOf(it, followsLocked = true, allowsWidthChange = false) }
            .firstOrNull { it.path.isOnEdge(start, 1) && it.path.isOnEdge(end, 1) }
    }

/** Cuts [track] in two at [at]. */
fun Router.breakTrack(track: PlacedItem, at: Point): Board {
    stop()
    val branch = world.branch()
    val isCut = world.itemsOf(track).firstOrNull()?.let { branch.split(it, at) } == true
    if (isCut) sync(book.after(RouteCommit(board, branch, numbers, random).board()))
    return board
}

/**
 * Puts [way] in the place of what the track between its ends on [layer] does now, so without the turns there. False where no
 * track has both ends of [way].
 */
fun Router.replaceWay(way: Polyline, layer: Layer, net: Int?): Boolean {
    stop()
    val branch = world.branch()
    val line = lineThrough(way.first(), way.last(), numbers.number(layer), net, branch) ?: return false
    val parts = line.path.splitBetween(line.path.nearestPoint(way.first()), line.path.nearestPoint(way.last()))
    val path = Polyline()
    for (part in listOf(parts.before, way, parts.after)) path.add(part)
    path.simplify(0)
    branch.takeOut(line)
    branch.add(line.like(path))
    sync(book.after(RouteCommit(board, branch, numbers, random).board()))
    return true
}

/** Commits the route under way, and starts another from its next anchor back to where it is now. Gives why it can not, or null. */
fun Router.continueFromEnd(): RouteRefusal? {
    val route = placement ?: return RouteRefusal.NOTHING_THERE
    if (route is BundlePlacer) return RouteRefusal.NOT_POSSIBLE
    val next = nextAnchor() ?: return RouteRefusal.NOTHING_THERE
    val end = route.end
    val number = if (route.layer in next.layers) route.layer else next.layers.start
    val isPair = route is PairPlacer
    commit()
    val item = world.at(next.at).firstOrNull { it.net == next.item.net && it.kind == next.item.kind && number in it.layers }
    val layer = numbers.layer(number)
    val refusal = if (isPair) startPair(next.at, item, layer, sizes) else startTrack(next.at, item, layer, sizes)
    if (refusal == null) move(end)
    return refusal
}

/** Has the route end in a via, or not any more. */
fun Router.toggleVia() {
    placement?.let { it.placesVia = !it.placesVia }
}

/** Whether the route is to end in a via. */
val Router.endsInVia: Boolean get() = placement?.placesVia == true

fun Router.switchLayer(layer: Layer): Boolean = placement?.switchLayer(numbers.number(layer)) == true

fun Router.flipPosture() {
    placement?.flipPosture()
}

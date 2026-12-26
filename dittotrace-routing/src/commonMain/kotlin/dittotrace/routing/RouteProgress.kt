package dittotrace.routing

/** How often a route is moved to its next anchor at most, to get there. */
private const val FINISH_STEPS = 5

/** Where the route under way can go on to, to complete its net: the nearest thing that is not joined to it yet. */
fun Router.nextAnchor(): NextAnchor? {
    val route = placement ?: return null
    val track = route.traces.firstOrNull() ?: return null
    if (track.segmentCount > 0) return route.world.nextAnchor(track)
    val joint = route.world.joint(route.start, route.layer, route.nets.first()) ?: return null
    return route.world.nearestUnjoined(joint)?.let { (item, anchor) -> NextAnchor(item.anchor(anchor), item.layers, item) }
}

/** Takes the route under way to its next anchor and fixes it there. Whether it got there. */
fun Router.finish(): Boolean {
    val route = placement ?: return false
    if (route is BundlePlacer) return route.finish()
    val next = nextAnchor() ?: return false
    var steps = FINISH_STEPS
    do {
        val before = route.end
        route.move(next.at, next.item)
        steps--
    } while (steps > 0 && route.end != before)
    return route.end == next.at && route.layer in next.layers && route.fix(next.at, next.item)
}

/** What the route under way changes, or null where there is none. */
fun Router.changes(): RouteChanges? {
    if (!isRouting) return null
    val now = current
    val heads = placement?.traces ?: drag?.dragged?.filterIsInstance<Line>()
    return RouteChanges(now.removed.mapNotNullTo(LinkedHashSet()) { it.parent?.item?.id }, now.added, heads.orEmpty())
}

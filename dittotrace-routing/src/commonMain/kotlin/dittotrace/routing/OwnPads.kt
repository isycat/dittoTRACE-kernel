package dittotrace.routing

/** Whether [via] is nearer than [room] to a pad of its own net, where its hole would draw the solder off. */
fun World.isAtOwnPad(via: RoutedVia, room: Int): Boolean = ownPadGap(via, room) < room

/** How far [via] is from the nearest pad of its own net, or [most] where none is nearer. */
internal fun World.ownPadGap(via: RoutedVia, most: Int): Int {
    var gap = most
    for (layer in via.layers.start..via.layers.end) {
        near(boxOf(via).inflated(most), LayerRange.of(layer)) { item ->
            val isMeant = item is Solid && item.net == via.net && item.isRoutable
            if (isMeant) item.shape(layer)?.let { gap = minOf(gap, it.clearanceTo(via.shape(layer))) }
            gap > 0
        }
    }
    return gap
}

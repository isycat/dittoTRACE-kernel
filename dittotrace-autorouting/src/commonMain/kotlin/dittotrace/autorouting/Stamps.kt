package dittotrace.autorouting

import dittotrace.geometry.Polyline
import dittotrace.geometry.last
import kotlin.math.sqrt

/** Works out which places the ways of a net keep others from. One thread uses it at a time. */
internal class Stamps(private val ground: Ground, private val distances: Distances) {
    private val lattice = ground.lattice
    private val layers = lattice.layers
    private val painter = Painter(lattice)

    /** A straight piece of a way, by its ends in the lattice; a via where the layer is the one after the last. */
    private inline fun forEachPiece(places: IntArray, action: (layer: Int, from: Int, to: Int) -> Unit) {
        var start = 0
        for (i in 1 until places.size) {
            val isVia = places[i] / lattice.size != places[i - 1] / lattice.size
            if (isVia) {
                if (start < i - 1) action(places[start] / lattice.size, places[start] % lattice.size, places[i - 1] % lattice.size)
                action(layers, places[i] % lattice.size, places[i] % lattice.size)
                start = i
            } else if (i - 1 > start && places[i] - places[i - 1] != places[i - 1] - places[i - 2]) {
                action(places[start] / lattice.size, places[start] % lattice.size, places[i - 1] % lattice.size)
                start = i - 1
            }
        }
        if (start < places.lastIndex || places.size == 1) {
            action(places[start] / lattice.size, places[start] % lattice.size, places.last() % lattice.size)
        }
    }

    /** The stamp of the way over [places] with [leads] to it, each of which is on the layer it leads to. */
    fun of(places: IntArray, sizes: SizeClass, leads: Pair<Polyline?, Polyline?>): List<Runs> {
        val stamp = List(ground.classes.size * (layers + 1)) { Runs(places.size) }
        for (other in ground.classes) {
            forEachPiece(places) { layer, from, to ->
                for (under in 0..layers) {
                    val isApart = layer < layers && under < layers && layer != under
                    if (isApart) continue
                    val reach = distances.between(sizes, layer, other, under)
                    if (reach > 0) paint(from, to, reach, under < layers, stamp[other.number * (layers + 1) + under])
                }
            }
            leads.first?.let { paint(it, places.first() / lattice.size, sizes, other, stamp) }
            leads.second?.let { paint(it, places.last() / lattice.size, sizes, other, stamp) }
        }
        return stamp
    }

    /** Paints the [lead], which goes from a pad to a place of the lattice. */
    private fun paint(lead: Polyline, layer: Int, sizes: SizeClass, other: SizeClass, stamp: List<Runs>) {
        for (under in listOf(layer, layers)) {
            val reach = distances.between(sizes, layer, other, under)
            val runs = stamp[other.number * (layers + 1) + under]
            lead.forEachSegment { (a, b) ->
                painter.capsule(a.x.toDouble(), a.y.toDouble(), b.x.toDouble(), b.y.toDouble(), reach, reach, runs)
            }
            val end = lead.last()
            if (under < layers) paintAround((end.x - lattice.origin.x) / lattice.pitch, (end.y - lattice.origin.y) / lattice.pitch, reach, runs)
        }
    }

    private fun paint(from: Int, to: Int, reach: Double, isForTracks: Boolean, runs: Runs) {
        val a = lattice.at(from)
        val b = lattice.at(to)
        painter.capsule(a.x.toDouble(), a.y.toDouble(), b.x.toDouble(), b.y.toDouble(), reach, reach, runs)
        if (!isForTracks) return
        paintAround(from % lattice.width, from / lattice.width, reach, runs)
        if (to != from) paintAround(to % lattice.width, to / lattice.width, reach, runs)
    }

    /**
     * Paints the places near the corner at ([x], [y]) that are far enough from it themselves, but have a diagonal step between them
     * whose middle is not.
     */
    private fun paintAround(x: Int, y: Int, reach: Double, runs: Runs) {
        var near = 0
        while ((2 * near + 1) * lattice.pitch / SQRT_2 < reach - 1) {
            val far = near + 1
            val isFar = sqrt((near * near + far * far).toDouble()) * lattice.pitch >= reach - 1
            if (isFar) for (side in listOf(-1, 1)) for (end in listOf(-1, 1)) {
                add(x + side * near, y + end * far, runs)
                add(x + side * far, y + end * near, runs)
            }
            near++
        }
    }

    private fun add(x: Int, y: Int, runs: Runs) {
        if (lattice.whole.contains(x, y)) runs.add(y, x, x)
    }

    fun put(link: Link) = change(link.stamp, 1, lattice.whole)

    fun take(link: Link) = change(link.stamp, -1, lattice.whole)

    /** Puts what [link] keeps others from in [area] on the maps. */
    fun put(link: Link, area: Window) = change(link.stamp, 1, area)

    fun take(link: Link, area: Window) = change(link.stamp, -1, area)

    private fun change(stamp: List<Runs>, by: Int, area: Window) {
        for ((i, runs) in stamp.withIndex()) {
            val kind = i % (layers + 1)
            val map = (i / (layers + 1)).let { if (kind == layers) ground.viaUse[it] else ground.trackUse[it][kind] }
            runs.forEach { y, from, to ->
                if (y in area.top..area.bottom) {
                    val row = y * lattice.width
                    for (at in row + maxOf(from, area.left)..row + minOf(to, area.right)) map[at] = (map[at] + by).toShort()
                }
            }
        }
    }

    /** Whether others than the [own] links of its net are in the way of [link], where all of them are on the maps. */
    fun isInTheWay(link: Link, own: List<Link>): Boolean {
        val first = link.sizes.number * (layers + 1)
        forEachClash(link) { layer, at ->
            val use = if (layer == layers) ground.viaUse[link.sizes.number][at] else ground.trackUse[link.sizes.number][layer][at]
            val x = at % lattice.width
            val y = at / lattice.width
            if (use > own.sumOf { it.stamp[first + layer].countAt(x, y) }) return true
        }
        return false
    }

    /** Calls [action] with each place of [link] that is in the way of what is on the maps; for vias with the layer after the last. */
    inline fun forEachClash(link: Link, action: (layer: Int, at: Int) -> Unit) {
        val use = ground.trackUse[link.sizes.number]
        val viaUse = ground.viaUse[link.sizes.number]
        for (i in link.places.indices) {
            val place = link.places[i]
            val layer = place / lattice.size
            val at = place - layer * lattice.size
            if (use[layer][at] > 0) action(layer, at)
            val isVia = i > 0 && link.places[i - 1] / lattice.size != layer
            if (isVia && viaUse[at] > 0) action(layers, at)
        }
    }

    private companion object {
        val SQRT_2 = sqrt(2.0)
    }
}

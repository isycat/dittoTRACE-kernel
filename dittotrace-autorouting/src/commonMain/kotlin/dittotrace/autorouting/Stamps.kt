package dittotrace.autorouting

import dittotrace.geometry.Polyline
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

    private fun paint(lead: Polyline, layer: Int, sizes: SizeClass, other: SizeClass, stamp: List<Runs>) {
        for (under in listOf(layer, layers)) {
            val reach = distances.between(sizes, layer, other, under)
            val cap = if (under < layers) sqrt(reach * reach + lattice.pitch.toDouble() * lattice.pitch / 2) else reach
            lead.forEachSegment { (a, b) ->
                val runs = stamp[other.number * (layers + 1) + under]
                painter.capsule(a.x.toDouble(), a.y.toDouble(), b.x.toDouble(), b.y.toDouble(), reach, cap, runs)
            }
        }
    }

    private fun paint(from: Int, to: Int, reach: Double, isForTracks: Boolean, runs: Runs) {
        val a = lattice.at(from)
        val b = lattice.at(to)
        val cap = if (isForTracks) capReach(reach) else reach
        painter.capsule(a.x.toDouble(), a.y.toDouble(), b.x.toDouble(), b.y.toDouble(), reach, cap, runs)
    }

    /**
     * How far from a corner in the lattice places have to be, so that no diagonal step between two of them is closer to it than
     * [reach]. The middle of a diagonal step can only be an odd number of half diagonals away.
     */
    private fun capReach(reach: Double): Double {
        val half = lattice.pitch / sqrt(2.0)
        var most = reach
        var distance = half
        while (distance < reach - 1) {
            val ends = sqrt(distance * distance + half * half)
            if (ends >= reach - 1) most = maxOf(most, ends + 1)
            distance += 2 * half
        }
        return most
    }

    fun put(link: Link) = change(link.stamp, 1)

    fun take(link: Link) = change(link.stamp, -1)

    private fun change(stamp: List<Runs>, by: Int) {
        for ((i, runs) in stamp.withIndex()) {
            val kind = i % (layers + 1)
            val map = (i / (layers + 1)).let { if (kind == layers) ground.viaUse[it] else ground.trackUse[it][kind] }
            runs.forEach { y, from, to ->
                for (at in y * lattice.width + from..y * lattice.width + to) map[at] = (map[at] + by).toShort()
            }
        }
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
}

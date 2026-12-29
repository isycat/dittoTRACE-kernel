package dittotrace.autorouting

import dittotrace.geometry.Polyline
import dittotrace.geometry.last
import dittotrace.work.forEachInParallel
import kotlin.math.sqrt

/** Works out which places the ways of a net keep others from. One thread uses it at a time. */
internal class Stamps(private val ground: Ground, private val distances: Distances) {
    private val lattice = ground.lattice
    private val layers = lattice.layers
    private val painter = Painter(lattice)

    /** How many places what is on one can keep others from at most. */
    private val gap = (distances.largest / lattice.pitch).toInt() + 1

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
                    val target = stamp[other.number * (layers + 1) + under]
                    paintFor(Kind(sizes, layer, from, to), other, under, target) { reach, runs ->
                        paint(from, to, reach, under < layers, runs)
                    }
                }
            }
            leads.first?.let { paint(it, places.first(), sizes, other, stamp) }
            leads.second?.let { paint(it, places.last(), sizes, other, stamp) }
        }
        return stamp.map(Runs::sorted)
    }

    /** The places right beside the way of [link]. */
    fun companyOf(link: Link): IntArray {
        val layer = link.places.first() / lattice.size
        return Company.of(link.places, distances.between(link.sizes, layer, link.sizes, layer), lattice)
    }

    /** What is on [layer], or a via, between two places. */
    private class Kind(val sizes: SizeClass, val layer: Int, val from: Int, val to: Int)

    /** Adds to [target] what [draw] paints for the kind [under] of [other], which can be nearer to it where local rules hold. */
    private inline fun paintFor(what: Kind, other: SizeClass, under: Int, target: Runs, draw: (Double, Runs) -> Unit) {
        val local = ground.local?.takeIf { it.isIn(windowOf(what)) }
        if (local == null) {
            val reach = distances.between(what.sizes, what.layer, other, under)
            if (reach > 0) draw(reach, target)
            return
        }
        val on = if (what.from in local && what.to in local) what.layer + layers + 1 else what.layer
        for (isInside in listOf(false, true)) {
            val reach = distances.between(what.sizes, on, other, if (isInside) under + layers + 1 else under)
            if (reach <= 0) continue
            val all = Runs()
            draw(reach, all)
            local.cut(all, isInside, target)
        }
    }

    private fun windowOf(what: Kind): Window {
        val x = listOf(what.from % lattice.width, what.to % lattice.width)
        val y = listOf(what.from / lattice.width, what.to / lattice.width)
        return Window(x.min(), y.min(), x.max(), y.max()).inflated(gap, lattice.whole)
    }

    /** Paints the [lead], which goes from a pad to a place of the lattice. */
    private fun paint(lead: Polyline, place: Int, sizes: SizeClass, other: SizeClass, stamp: List<Runs>) {
        val layer = place / lattice.size
        val at = place % lattice.size
        for (under in listOf(layer, layers)) {
            val target = stamp[other.number * (layers + 1) + under]
            paintFor(Kind(sizes, layer, at, at), other, under, target) { reach, runs ->
                lead.forEachSegment { (a, b) -> painter.capsule(a, b, reach, reach, runs) }
                val end = lead.last()
                val x = (end.x - lattice.origin.x) / lattice.pitch
                val y = (end.y - lattice.origin.y) / lattice.pitch
                if (under < layers) paintAround(x, y, reach, runs)
            }
        }
    }

    private fun paint(from: Int, to: Int, reach: Double, isForTracks: Boolean, runs: Runs) {
        val a = lattice.at(from)
        val b = lattice.at(to)
        painter.capsule(a, b, reach, reach, runs)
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
            if (isFar) addAround(x, y, near, runs)
            near++
        }
    }

    /** Adds the eight places that are [near] steps off ([x], [y]) one way and one more the other way. */
    private fun addAround(x: Int, y: Int, near: Int, runs: Runs) {
        val far = near + 1
        for (side in listOf(-1, 1)) {
            for (end in listOf(-1, 1)) {
                add(x + side * near, y + end * far, runs)
                add(x + side * far, y + end * near, runs)
            }
        }
    }

    private fun add(x: Int, y: Int, runs: Runs) {
        if (lattice.whole.contains(x, y)) runs.add(y, x, x)
    }

    /** Takes the links [gone] off the maps and puts [news] on them. */
    fun change(gone: List<Link>, news: List<Link>) {
        forEachInParallel(ground.classes.size * (layers + 1)) { i ->
            val kind = i % (layers + 1)
            val map = (i / (layers + 1)).let { if (kind == layers) ground.viaUse[it] else ground.trackUse[it][kind] }
            for (link in gone) change(link.stamp[i], map, -1)
            for (link in news) change(link.stamp[i], map, 1)
        }
        for (link in gone) Company.change(ground, link, -1)
        for (link in news) Company.change(ground, link, 1)
    }

    private fun change(runs: Runs, map: ShortArray, by: Int) = runs.forEach { y, from, to ->
        for (at in y * lattice.width + from..y * lattice.width + to) map[at] = (map[at] + by).toShort()
    }

    /** Whether others than the [own] links of its net are in the way of [link], where all of them are on the maps. */
    fun isInTheWay(link: Link, own: List<Link>): Boolean {
        forEachClash(link, own) { _, _, _ -> return true }
        return false
    }

    /** Whether [link] keeps [other], which is of another net, from one of its places. */
    fun isOnPlaceOf(link: Link, other: Link): Boolean {
        val first = other.sizes.number * (layers + 1)
        for (i in other.places.indices) {
            val place = other.places[i]
            val at = place % lattice.size
            val x = at % lattice.width
            val y = at / lattice.width
            if (link.stamp[first + place / lattice.size].countAt(x, y) > 0) return true
            val isVia = i > 0 && other.places[i - 1] / lattice.size != place / lattice.size
            if (isVia && link.stamp[first + layers].countAt(x, y) > 0) return true
        }
        return false
    }

    /**
     * Calls [action] with each place of [link], by its index, layer and place on that, where others than the [own] links of its net are in
     * the way, where all of them are on the maps. For vias the layer is the one after the last.
     */
    inline fun forEachClash(link: Link, own: List<Link>, action: (index: Int, layer: Int, at: Int) -> Unit) {
        val use = ground.trackUse[link.sizes.number]
        val viaUse = ground.viaUse[link.sizes.number]
        for (i in link.places.indices) {
            val place = link.places[i]
            val layer = place / lattice.size
            val at = place - layer * lattice.size
            if (use[layer][at] > 0 && use[layer][at] > countOf(own, link.sizes, layer, at)) action(i, layer, at)
            val isVia = i > 0 && link.places[i - 1] / lattice.size != layer
            if (isVia && viaUse[at] > 0 && viaUse[at] > countOf(own, link.sizes, layers, at)) action(i, layers, at)
        }
    }

    private fun countOf(links: List<Link>, sizes: SizeClass, layer: Int, at: Int): Int {
        val x = at % lattice.width
        val y = at / lattice.width
        return links.sumOf { it.stamp[sizes.number * (layers + 1) + layer].countAt(x, y) }
    }

    private companion object {
        val SQRT_2 = sqrt(2.0)
    }
}

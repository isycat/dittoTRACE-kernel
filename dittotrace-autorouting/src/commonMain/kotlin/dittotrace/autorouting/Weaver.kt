package dittotrace.autorouting

import dittotrace.geometry.CornerMode
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
import dittotrace.geometry.cornerTrace
import dittotrace.geometry.first
import dittotrace.geometry.last
import dittotrace.geometry.nearestPoint
import dittotrace.geometry.reversed
import dittotrace.geometry.simplify
import dittotrace.routing.LayerRange
import dittotrace.routing.Line
import dittotrace.routing.RoutedArc
import dittotrace.routing.RoutedItem
import dittotrace.routing.RoutedSegment
import dittotrace.routing.RoutedVia
import dittotrace.routing.RoutingBench
import dittotrace.routing.Solid
import dittotrace.routing.World
import dittotrace.routing.at
import dittotrace.routing.firstObstacle

/** Makes tracks and vias out of the ways of nets. Each is held against the rules as it is, so nothing that breaks one gets through. */
internal class Weaver(
    private val bench: RoutingBench,
    private val ground: Ground,
    private var viasLeft: Int,
    private val force: Force? = null,
) {
    private val lattice = ground.lattice

    /** What is laid. */
    val branch: World = bench.world.branch()
    private val lines = ArrayList<Line>()
    private val vias = ArrayList<RoutedVia>()

    /** How many vias were laid. */
    val viaCount: Int get() = vias.size

    /** Lays the links of [plan] that have room, and says how many those are. */
    fun lay(plan: NetPlan): Int {
        var count = 0
        val junctions = plan.links.flatMapTo(HashSet()) { listOf(it.places.first(), it.places.last()) }
        val vias = HashSet<Int>()
        for (link in plan.links) {
            val (tracks, holes) = pieces(link, junctions, plan.net)
            val news = holes.filter { vias.add(it) }.map { RoutedVia(lattice.at(it), ground.viaAt(it, link.sizes), plan.net) }
            if (news.size > viasLeft || !hasRoom(tracks + news)) continue
            viasLeft -= news.size
            news.forEach(branch::add)
            this.vias += news
            for (track in tracks) {
                branch.add(track)
                lines += track
            }
            count++
        }
        return count
    }

    /** Whether nothing is in the way of [items], or only what can be pushed out, which is done then. */
    private fun hasRoom(items: List<RoutedItem>): Boolean {
        val pushed = ArrayList<RoutedItem>()
        for (item in items) {
            while (true) {
                val obstacle = branch.firstObstacle(item) ?: break
                val other = force?.yielding(obstacle.item)
                if (other == null) {
                    pushed.forEach(branch::add)
                    return false
                }
                branch.remove(other)
                pushed += other
            }
        }
        return true
    }

    /** The tracks of [link] between its vias and [junctions], and where its vias are. */
    private fun pieces(link: Link, junctions: Set<Int>, net: Int): Pair<List<Line>, List<Int>> {
        val tracks = ArrayList<Line>()
        val vias = ArrayList<Int>()
        val places = link.places
        fun finish(from: Int, to: Int) {
            val layer = places[from] / lattice.size
            val path = Polyline()
            if (from == 0) path.add(link.leads.first ?: leadFrom(places[0], net, link.sizes))
            for (i in turns(places, from, to)) path.add(lattice.at(places[i] % lattice.size))
            if (to == places.lastIndex) path.add((link.leads.second ?: leadFrom(places[to], net, link.sizes)).reversed())
            path.simplify(0)
            if (path.segmentCount > 0) tracks += Line(path, link.sizes.widths[layer], LayerRange.of(layer), net)
        }
        var start = 0
        for (i in 1 until places.size) {
            if (places[i] / lattice.size != places[i - 1] / lattice.size) {
                finish(start, i - 1)
                vias += places[i] % lattice.size
                start = i
            } else if (places[i] in junctions && i < places.lastIndex) {
                finish(start, i)
                start = i
            }
        }
        finish(start, places.lastIndex)
        return tracks to vias
    }

    /** The indices of the first and last of [places] in between, and of those where a track turns, as most lie on the way between two others. */
    private fun turns(places: IntArray, from: Int, to: Int): List<Int> =
        (from..to).filter { it == from || it == to || places[it] - places[it - 1] != places[it + 1] - places[it] }

    /** The way from the middle of the pad, via or track at [place] to there, or nothing where neither is there. */
    private fun leadFrom(place: Int, net: Int, sizes: SizeClass): Polyline {
        val layer = place / lattice.size
        val at = lattice.at(place % lattice.size)
        val anchor = bench.world.at(at).filter {
            it.net == net && layer in it.layers
        }.sortedBy { it.kind }.firstNotNullOfOrNull { anchorOf(it, at) }
        if (anchor == null || anchor == at) return Polyline()
        val ways = listOf(true, false).map { cornerTrace(anchor, at, it, CornerMode.MITERED_45) }
        return ways.firstOrNull { branch.firstObstacle(Line(it, sizes.widths[layer], LayerRange.of(layer), net)) == null } ?: ways[0]
    }

    private fun anchorOf(item: RoutedItem, near: Point): Point? = when (item) {
        is Solid -> if (item.isRoutable) item.at + item.offset else null
        is RoutedVia -> item.at
        is RoutedSegment -> item.segment.nearestPoint(near)
        is RoutedArc -> item.arc.nearestPoint(near)
        else -> null
    }

    /** Makes all tracks shorter and simpler where there is room for that, or only their ends at pads. */
    fun tidy(isEndsOnly: Boolean) = Tidying(bench.rules.book, branch, lines, vias, isEndsOnly).run()
}

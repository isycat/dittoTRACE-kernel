package dittotrace.board.connectivity

import dittotrace.geometry.JoinedSets
import dittotrace.geometry.NearestPair
import dittotrace.geometry.Point
import dittotrace.geometry.PointList
import dittotrace.geometry.WeightedEdges
import dittotrace.geometry.forEach
import dittotrace.geometry.forEachNeighbours
import dittotrace.geometry.nearestPoints
import dittotrace.geometry.outline
import dittotrace.geometry.squaredDistanceTo
import dittotrace.geometry.toReal
import dittotrace.model.LayerSet

/** A place on the copper of a node where a track can go on. */
data class Joint(val at: Point, val node: Node)

/** Two places that are on the same net and are not joined. */
data class Gap(val from: Joint, val to: Joint) {
    val length: Double get() = (to.at - from.at).toReal().length
}

/**
 * The shortest lines that join [clusters]. They go between joints of neighbours in a triangulation, for the shortest of all
 * are always among those, and end at the nearest points of zones where a joint is on one.
 */
internal fun findGaps(clusters: List<Cluster>, neighbours: (Node) -> List<Node>): List<Gap> {
    val joints = ArrayList<Joint>()
    val clusterOf = ArrayList<Int>()
    clusters.forEachIndexed { number, cluster ->
        for (node in cluster.nodes) {
            for (at in node.joints) {
                joints += Joint(at, node)
                clusterOf += number
            }
        }
    }
    val order = joints.indices.sortedWith(compareBy({ joints[it].at }, { it }))
    val sorted = order.map(joints::get)
    val sets = JoinedSets(sorted.size)
    val firsts = HashMap<Int, Int>()
    for (i in sorted.indices) sets.join(firsts.getOrPut(clusterOf[order[i]]) { i }, i)
    if (sets.groupCount <= 1) return emptyList()
    val edges = candidates(sorted) { clusterOf[order[it]] }
    return buildList { sets.joinByLeast(edges) { a, b -> add(Gap(sorted[a], sorted[b]).toZones(neighbours)) } }
}

/** The lines between neighbouring places, and those between joints at the same place that are on different layers or apart. */
private fun candidates(joints: List<Joint>, clusterOf: (Int) -> Int): WeightedEdges {
    val edges = WeightedEdges(3 * joints.size)
    val places = PointList(joints.size)
    val firsts = ArrayList<Int>()
    for (i in joints.indices) {
        if (i == 0 || joints[i].at != joints[i - 1].at) {
            places.add(joints[i].at)
            firsts += i
        } else if (clusterOf(i) != clusterOf(firsts.last())) {
            edges.add(firsts.last(), i, 1)
        }
    }
    forEachNeighbours(places) { a, b -> edges.add(firsts[a], firsts[b], (places[b] - places[a]).toReal().length.toLong()) }
    return edges
}

/** This line with its ends moved to the zones the joints are on, where those come nearer. */
private fun Gap.toZones(neighbours: (Node) -> List<Node>): Gap {
    val aroundFrom = neighbours(from.node)
    val aroundTo = neighbours(to.node)
    return when {
        aroundFrom.none { it.covers(from.at) } -> copy(to = to.nearestOnZones(from.at, from.node.layers, aroundTo))
        aroundTo.none { it.covers(to.at) } -> copy(from = from.nearestOnZones(to.at, to.node.layers, aroundFrom))
        else -> betweenZones(aroundFrom.filterIsInstance<Node.Island>(), aroundTo.filterIsInstance<Node.Island>())
    }
}

private fun Joint.nearestOnZones(other: Point, layers: LayerSet, around: List<Node>): Joint {
    var best = this
    var least = at.squaredDistanceTo(other)
    for (island in around) {
        if (island !is Node.Island || island.layer !in layers) continue
        island.area.outline(0).points.forEach { p ->
            val distance = p.squaredDistanceTo(other)
            val isBefore = distance == least && best.node is Node.Island && p < best.at
            if (distance < least || isBefore) {
                best = Joint(p, island)
                least = distance
            }
        }
    }
    return best
}

/** Tries the few pairs of zones whose middles are nearest. */
private fun Gap.betweenZones(ofFrom: List<Node.Island>, ofTo: List<Node.Island>): Gap {
    val pairs = ofFrom.flatMap { a -> ofTo.map { b -> a to b } }
        .sortedWith(compareBy({ (a, b) -> a.box.center.squaredDistanceTo(b.box.center) }, { it.first }, { it.second }))
    var best: Gap? = null
    var least = Long.MAX_VALUE
    for ((a, b) in pairs.take(PAIRS_TRIED)) {
        if (a === b) continue
        val nearest: NearestPair = a.area.outline(0).nearestPoints(b.area.outline(0)) ?: continue
        if (nearest.squaredDistance < least) {
            least = nearest.squaredDistance
            best = Gap(Joint(nearest.first, a), Joint(nearest.second, b))
        }
    }
    return best ?: this
}

private const val PAIRS_TRIED = 3

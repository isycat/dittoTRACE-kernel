package dittotrace.board.connectivity

import dittotrace.board.ItemKey
import dittotrace.board.Nets
import dittotrace.geometry.Point
import dittotrace.geometry.distanceTo
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.model.copperStack

/** Whether nothing [joint] is on goes on from there. */
fun Connectivity.isLoose(joint: Joint): Boolean {
    val node = joint.node
    val joined = neighbours(node)
    val width = when (node) {
        is Node.ViaNode -> return joined.size < 2
        is Node.TrackNode -> node.track.width
        is Node.ShapeNode -> node.shape.graphic.stroke.width.takeIf { node.joints.size > 1 }
        is Node.PadNode, is Node.Island -> null
    } ?: return joined.isEmpty()
    return joined.none { it.covers(joint.at, (width / 2.0).rounded()) }
}

/**
 * Where the track or via at [key] has an end that is joined to nothing, or null where it has none. A via has one where all
 * it is joined to is on one layer. A track that is all in a pad or a via has none if [isPadEnough].
 */
fun Connectivity.looseEnd(key: ItemKey, isPadEnough: Boolean): Point? = when (val node = nodes(key).singleOrNull()) {
    is Node.TrackNode -> looseEnd(node, isPadEnough)
    is Node.ViaNode -> node.via.at.takeIf {
        val joined = neighbours(node)
        if (joined.isEmpty()) node.net != Nets.NONE else joined.all { it.firstLayer == joined[0].firstLayer }
    }
    else -> null
}

/** Pads that go through the board are taken to begin on its front. */
private val Node.firstLayer: Layer get() =
    if (this is Node.PadNode && pad.pad.hasHole) Layer.FRONT_COPPER else layers.copperStack().first()

private fun Connectivity.looseEnd(node: Node.TrackNode, isPadEnough: Boolean): Point? {
    val (start, end) = node.joints
    val reach = (node.track.width / 2.0).rounded()
    val layer = node.track.layer
    var startCount = 0
    var endCount = 0
    for (other in neighbours(node)) {
        val copper = if (other is Node.Through && !hasRing(other.key, layer)) other.copper(layer) else other.ringed(layer)
        val isAtStart = copper.collides(start, reach)
        val isAtEnd = copper.collides(end, reach)
        when {
            isAtStart && isAtEnd -> {
                if (other is Node.Island || (isPadEnough && other is Node.Through)) return null
                if (other.distanceTo(start) < other.distanceTo(end)) startCount++ else endCount++
            }
            isAtStart -> startCount++
            isAtEnd -> endCount++
        }
        if (startCount > 0 && endCount > 0) return null
    }
    return if (startCount == 0) start else end
}

private fun Node.distanceTo(p: Point): Double = when (this) {
    is Node.PadNode -> pad.at.distanceTo(p)
    is Node.ShapeNode -> shape.figure.anchor.distanceTo(p)
    else -> joints.minOf { it.distanceTo(p) }
}

/** What the fill of a zone on one layer has that joins nothing: the numbers of its polygons. */
class LooseIslands(
    /** Polygons that no pad is joined to. */
    val unconnected: List<Int>,
    /** Polygons that are joined to one other thing only. */
    val joinedOnce: List<Int>,
)

/** The islands of the zone under [handle] that are of no use, by layer. */
fun Connectivity.looseIslands(handle: Int): Map<Layer, LooseIslands> {
    val islands = nodes(ItemKey(handle)).filterIsInstance<Node.Island>()
    if (islands.isEmpty()) return emptyMap()
    val net = islands[0].net
    val orphaned = if (net ==
        Nets.NONE
    ) {
        islands.toSet()
    } else {
        wiring(net).clusters.filter { it.isOrphaned }.flatMapTo(HashSet()) { it.nodes }
    }
    return islands.groupBy { it.layer }.mapValues { (_, all) ->
        val (loose, held) = all.partition { it in orphaned }
        LooseIslands(loose.map { it.number }, held.filter { neighbours(it).size == 1 }.map { it.number })
    }
}

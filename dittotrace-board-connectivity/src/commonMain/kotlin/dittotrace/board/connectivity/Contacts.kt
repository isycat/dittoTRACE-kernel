package dittotrace.board.connectivity

import dittotrace.geometry.collides
import dittotrace.geometry.outline
import dittotrace.model.Layer

/** Whether the copper of two nodes meets. Of nodes that keep their nets, only those of the same net can. */
internal fun meet(a: Node, b: Node): Boolean = when {
    a.key == b.key -> false
    !a.followsNet && !b.followsNet && a.net != b.net -> false
    !a.box.intersects(b.box) -> false
    a is Node.Island && b is Node.Island -> islandsMeet(a, b)
    a is Node.Island -> meetsIsland(b, a)
    b is Node.Island -> meetsIsland(a, b)
    else -> (a.layers and b.layers).any { meet(a, b, it) }
}

/** Whether the copper of both on [layer] meets, without rings that are only there if it does. */
internal fun meet(a: Node, b: Node, layer: Layer): Boolean = a.copper(layer).collides(b.copper(layer))

private fun meetsIsland(node: Node, island: Node.Island): Boolean {
    val layer = island.layer
    if (layer !in node.layers) return false
    if (node is Node.Through && (node.isPassedByZones(layer) || layer in node.cleared)) return false
    return node.joints.any(island.index::covers) || island.index.meets(node.ringed(layer))
}

private fun islandsMeet(a: Node.Island, b: Node.Island): Boolean {
    if (a.layer != b.layer) return false
    fun hasCornerIn(one: Node.Island, other: Node.Island): Boolean {
        val outline = one.area.outline(0).points
        for (i in 0 until outline.size) if (outline[i] in other.box && other.index.covers(outline[i])) return true
        return false
    }
    return hasCornerIn(a, b) || hasCornerIn(b, a)
}

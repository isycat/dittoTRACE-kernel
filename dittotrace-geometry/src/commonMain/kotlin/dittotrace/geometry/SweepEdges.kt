package dittotrace.geometry

import dittotrace.maths.nearestEven

internal fun ClipSweep.bottomOf(e: Int) = Point(bottom[e])

internal fun ClipSweep.topOf(e: Int) = Point(top[e])

internal fun ClipSweep.vertexAt(v: Int) = Point(input.at[v])

internal fun ClipSweep.isLevel(e: Int) = topOf(e).y == bottomOf(e).y

internal fun ClipSweep.isHot(e: Int) = ring[e] != null

internal fun ClipSweep.isFront(e: Int) = checkNotNull(ring[e]).frontEdge == e

internal fun ClipSweep.isHighest(e: Int) = input.isHighest(topVertex[e])

internal fun ClipSweep.nextVertex(e: Int) = if (direction[e] > 0) input.next[topVertex[e]] else input.previous[topVertex[e]]

/** The top of the edge beside the lowest point that [e] starts from. */
internal fun ClipSweep.topOfPartner(e: Int): Point {
    val v = topVertex[e]
    return vertexAt(if (direction[e] > 0) input.previous[input.previous[v]] else input.next[input.next[v]])
}

internal fun ClipSweep.xAt(e: Int, y: Int): Long {
    val from = bottomOf(e)
    val to = topOf(e)
    return when {
        y == to.y || to.x == from.x -> to.x.toLong()
        y == from.y -> from.x.toLong()
        else -> from.x + (slope[e] * (y.toDouble() - from.y)).nearestEven()
    }
}

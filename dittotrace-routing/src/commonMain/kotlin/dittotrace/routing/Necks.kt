package dittotrace.routing

import dittotrace.geometry.Direction
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.add

/** A straight narrow piece of a track between the middle of a pad and [end], where there is room for the track as wide as it is to be. */
internal class Neck(val from: Point, val end: Point, val width: Int, val net: Int, val layer: Int) {
    val length: Long get() = (end - from).length.toLong()

    fun line(): Line = Line(Polyline(listOf(from, end)), width, LayerRange.of(layer), net)
}

/**
 * The ways to leave [pad] by a narrow piece where a track of [width] is too wide for it: wider than the pad or too close to what is beside
 * that. The narrow piece is at least [least] wide. Empty where the track needs none, or where even that has no room.
 */
internal fun World.necksAt(pad: Solid, layer: Int, width: Int, least: Int): List<Neck> {
    val box = pad.shape(layer)?.box ?: return emptyList()
    val narrow = maxOf(least, minOf(width.toLong(), box.width, box.height).toInt()).coerceAtLeast(1)
    if (narrow >= width && isFree(pad.at, pad.at, width, layer, pad.net)) return emptyList()
    return Direction.entries.mapNotNull { way ->
        listOf(narrow, least.coerceAtLeast(1)).distinct().firstNotNullOfOrNull { neckTowards(pad, way, layer, width, it) }
    }.sortedBy { it.length }
}

private fun World.neckTowards(pad: Solid, way: Direction, layer: Int, width: Int, narrow: Int): Neck? {
    val box = pad.shape(layer)?.box ?: return null
    val corners = listOf(box.origin, box.end, Point(box.left, box.bottom), Point(box.right, box.top))
    val edge = corners.maxOf { way.ahead(it - pad.at) } / way.stride
    val step = (width / STEPS_PER_WIDTH).coerceAtLeast(1)
    val first = (edge / step / way.stride).toInt() + 1
    for (i in first..first + MOST_STEPS) {
        val end = pad.at + way.step * (i * step)
        if (!isFree(pad.at, end, narrow, layer, pad.net)) return null
        if (isFree(end, end, width, layer, pad.net)) return Neck(pad.at, end, narrow, pad.net, layer)
    }
    return null
}

private fun World.isFree(a: Point, b: Point, width: Int, layer: Int, net: Int): Boolean {
    val path = Polyline(listOf(a)).also { it.add(b, allowDuplicate = true) }
    return firstObstacle(Line(path, width, LayerRange.of(layer), net)) == null
}

private const val STEPS_PER_WIDTH = 4
private const val MOST_STEPS = 60

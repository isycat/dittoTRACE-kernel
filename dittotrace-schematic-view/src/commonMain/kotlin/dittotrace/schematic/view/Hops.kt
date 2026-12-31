package dittotrace.schematic.view

import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.squaredDistanceTo
import dittotrace.maths.rounded
import dittotrace.schematic.Line
import dittotrace.schematic.isWired
import kotlin.math.abs
import kotlin.math.sqrt

/** An arc by which a wire passes over another. */
internal class Hop(val start: Point, val mid: Point, val end: Point)

/** Whether this is the line that hops where it crosses [other]: the one that is less steep, or of two as steep the one that falls. */
private fun Line.hopsOver(other: Line): Boolean {
    val dx = abs(end.x.toLong() - start.x)
    val dy = abs(end.y.toLong() - start.y)
    val otherDx = abs(other.end.x.toLong() - other.start.x)
    val otherDy = abs(other.end.y.toLong() - other.start.y)
    val steepness = (dy * otherDx).compareTo(otherDy * dx)
    return steepness < 0 || (steepness == 0 && rises && !other.rises)
}

/** Whether the line goes up to its right. */
private val Line.rises: Boolean get() = ((end.x.toLong() - start.x) < 0) != ((end.y.toLong() - start.y) < 0)

/** Where [line] hops over others, from its start on, in arcs of this [radius]. */
internal fun SheetView.hops(line: Line, handle: Int, radius: Double): List<Hop> {
    val own = Segment(line.start, line.end)
    val crossings = near(Box.ofCorners(line.start, line.end)).mapNotNull { other ->
        val crossed = (file.items[other] as? Line)?.takeIf { it.isWired && other != handle }
        if (crossed == null || !line.hopsOver(crossed)) return@mapNotNull null
        val ends = setOf(line.start, line.end, crossed.start, crossed.end)
        own.crossing(Segment(crossed.start, crossed.end))?.takeIf { it !in ends }
    }.distinct().sortedBy { it.squaredDistanceTo(line.start) }
    val dx = (line.end.x.toLong() - line.start.x).toDouble()
    val dy = (line.end.y.toLong() - line.start.y).toDouble()
    val length = sqrt(dx * dx + dy * dy)
    val along = Point((radius * dx / length).rounded(), (radius * dy / length).rounded())
    val isBackward = dx < 0 || (dx == 0.0 && dy < 0)
    val up = if (isBackward) Point(-along.y, along.x) else Point(along.y, -along.x)
    return crossings.map { Hop(it - along, it + up, it + along) }
}

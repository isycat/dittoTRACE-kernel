package dittotrace.geometry

import dittotrace.maths.rounded
import dittotrace.maths.roundedToLong
import kotlin.math.abs

/**
 * Lines with each of [slopes], [spacing] apart, over the filled parts. With a [lineLength] the lines are only that long
 * at both ends of a run.
 */
fun PolygonSet.hatchLines(slopes: List<Double>, spacing: Int, lineLength: Int = -1): List<Segment> {
    if (cornerCount == 0) return emptyList()
    var box = Box.EMPTY
    forEachContour { box = box.merged(it.box) }
    val lines = mutableListOf<Segment>()
    for (slope in slopes) {
        val highX = if (slope > 0) box.left else box.right
        val lowX = if (slope > 0) box.right else box.left
        val end = (box.bottom - slope * highX).roundedToLong()
        var offset = (box.top - slope * lowX).roundedToLong() / spacing * spacing
        while (offset < end) {
            addHatchLine(slope, offset, box, lineLength, lines)
            offset += spacing
        }
    }
    return lines
}

private fun PolygonSet.addHatchLine(slope: Double, offset: Long, box: Box, lineLength: Int, lines: MutableList<Segment>) {
    val crossings = mutableListOf<Point>()
    forEachContour { line ->
        line.forEachSegment { side -> side.crossingWithLine(slope, offset.toDouble())?.let { if (it in box) crossings.add(it) } }
    }
    if (crossings.size > 2) crossings.sortByDescending { it.x }
    for (i in 0 until crossings.size - 1) {
        val a = crossings[i]
        val b = crossings[i + 1]
        val middle = Point(((a.x.toLong() + b.x) / 2).toInt(), ((a.y.toLong() + b.y) / 2).toInt())
        if (a == b || !contains(middle, 1)) continue
        val dx = b.x - a.x
        if (lineLength == -1 || abs(dx) < 2 * lineLength) {
            lines.add(Segment(a, b))
            continue
        }
        val run = if (dx > 0) lineLength else -lineLength
        val rise = (b.y.toDouble() - a.y) / dx
        lines.add(Segment(a, Point(a.x + run, (a.y + run * rise).rounded())))
        lines.add(Segment(b, Point(b.x - run, (b.y - run * rise).rounded())))
    }
}

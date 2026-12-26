package dittotrace.autorouting

import dittotrace.geometry.CompoundShape
import dittotrace.geometry.Disc
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.NoShape
import dittotrace.geometry.Polyline
import dittotrace.geometry.Shape
import dittotrace.geometry.SimplePolygon
import dittotrace.geometry.ThickSegment
import kotlin.math.abs
import kotlin.math.sqrt

/** Finds the places of a [lattice] that are on shapes, or closer to them than some distance. One thread uses it at a time. */
internal class Painter(private val lattice: Lattice) {
    private var crossings = DoubleArray(16)
    private var crossingCount = 0

    /**
     * Adds to [runs] all places that are closer than [reach] to [shape]. A track between two places can come closer to a corner than
     * both of them are. So where [isForTracks], places a bit further from corners count too.
     */
    fun paint(shape: Shape, reach: Double, isForTracks: Boolean, runs: Runs) {
        when (shape) {
            is NoShape -> Unit
            is CompoundShape -> shape.parts.forEach { paint(it, reach, isForTracks, runs) }
            is Disc -> {
                val x = shape.center.x.toDouble()
                val y = shape.center.y.toDouble()
                capsule(x, y, x, y, 0.0, capReach(shape.radius + reach, isForTracks), runs)
            }
            is ThickSegment -> {
                val r = shape.width / 2.0 + reach
                val (a, b) = shape.segment
                capsule(a.x.toDouble(), a.y.toDouble(), b.x.toDouble(), b.y.toDouble(), r, capReach(r, isForTracks), runs)
            }
            is SimplePolygon -> outline(shape.outline, reach, isForTracks, runs)
            else -> for (polygon in shape.toPolygons(CURVE_ERROR, ErrorSide.OUTSIDE).polygons) {
                // What is in a hole can not get out, so holes count as filled.
                outline(polygon.outline, reach, isForTracks, runs)
            }
        }
    }

    /** Adds the places that are at most [accuracy] outside of [polygons]' outlines and not in their holes. */
    fun inside(contours: List<Polyline>, runs: Runs) = fill(contours, runs)

    private fun outline(line: Polyline, reach: Double, isForTracks: Boolean, runs: Runs) {
        fill(listOf(line), runs)
        val cap = capReach(reach, isForTracks)
        for (i in line.points.indices) {
            val a = line[i]
            val b = line[if (i == line.lastIndex) 0 else i + 1]
            capsule(a.x.toDouble(), a.y.toDouble(), b.x.toDouble(), b.y.toDouble(), reach, cap, runs)
        }
    }

    /** How far from a corner places have to be, so that a diagonal step between two of them is [reach] from it. */
    private fun capReach(reach: Double, isForTracks: Boolean): Double {
        val pitch = lattice.pitch.toDouble()
        return if (isForTracks) sqrt(reach * reach + pitch * pitch / 2) else reach
    }

    /** The places closer than [reach] to the line from a to b, beside it, and closer than [cap] to its ends. */
    fun capsule(ax: Double, ay: Double, bx: Double, by: Double, reach: Double, cap: Double, runs: Runs) {
        val most = maxOf(reach, cap)
        val length = sqrt((bx - ax) * (bx - ax) + (by - ay) * (by - ay))
        // The rectangle beside the line.
        val nx = if (length == 0.0) 0.0 else -(by - ay) / length * reach
        val ny = if (length == 0.0) 0.0 else (bx - ax) / length * reach
        for (row in lattice.rowFrom(minOf(ay, by) - most)..lattice.rowTo(maxOf(ay, by) + most)) {
            val y = lattice.origin.y + row * lattice.pitch.toDouble()
            var from = Double.MAX_VALUE
            var to = -Double.MAX_VALUE
            fun disc(cx: Double, cy: Double) {
                val rest = cap * cap - (y - cy) * (y - cy)
                if (rest <= 0) return
                val half = sqrt(rest)
                from = minOf(from, cx - half)
                to = maxOf(to, cx + half)
            }
            fun side(px: Double, py: Double, qx: Double, qy: Double) {
                if (y < minOf(py, qy) || y > maxOf(py, qy)) return
                val flat = abs(qy - py) < FLAT
                val x = if (flat) px else px + (qx - px) * (y - py) / (qy - py)
                val other = if (flat) qx else x
                from = minOf(from, x, other)
                to = maxOf(to, x, other)
            }
            disc(ax, ay)
            if (length > 0) {
                disc(bx, by)
                if (reach > 0) {
                    side(ax + nx, ay + ny, bx + nx, by + ny)
                    side(bx + nx, by + ny, bx - nx, by - ny)
                    side(bx - nx, by - ny, ax - nx, ay - ny)
                    side(ax - nx, ay - ny, ax + nx, ay + ny)
                }
            }
            // A place that is just as far off as asked is free.
            if (to > from) runs.add(row, lattice.columnFrom(from + TOUCH), lattice.columnTo(to - TOUCH))
        }
    }

    /** The places within [contours], by whether an odd number of their sides is left of them. */
    private fun fill(contours: List<Polyline>, runs: Runs) {
        val box = contours.first().box
        for (row in lattice.rowFrom(box.top.toDouble())..lattice.rowTo(box.bottom.toDouble())) {
            // Half a nanometre off, so that no corner is on the row.
            val y = lattice.origin.y + row * lattice.pitch + HALF
            crossingCount = 0
            for (line in contours) cross(line, y)
            crossings.sort(0, crossingCount)
            for (i in 0 until crossingCount - 1 step 2) {
                runs.add(row, lattice.columnFrom(crossings[i]), lattice.columnTo(crossings[i + 1]))
            }
        }
    }

    private fun cross(line: Polyline, y: Double) {
        var before = line[line.lastIndex]
        for (i in line.points.indices) {
            val next = line[i]
            if ((before.y < y) != (next.y < y)) {
                if (crossingCount == crossings.size) crossings = crossings.copyOf(crossingCount * 2)
                crossings[crossingCount++] = before.x + (next.x.toDouble() - before.x) * (y - before.y) / (next.y.toDouble() - before.y)
            }
            before = next
        }
    }

    private companion object {
        const val CURVE_ERROR = 5_000
        const val TOUCH = 0.6
        const val HALF = 0.5
        const val FLAT = 1e-6
    }
}

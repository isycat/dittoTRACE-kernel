package dittotrace.board.zones

import dittotrace.board.ZoneStyle
import dittotrace.board.ZoneStyle.Thieving.Pattern
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.RowIndex
import dittotrace.geometry.addCircle
import dittotrace.geometry.chamfered
import dittotrace.geometry.crossings
import dittotrace.geometry.deflate
import dittotrace.geometry.filleted
import dittotrace.geometry.forgetArcs
import dittotrace.geometry.intersect
import dittotrace.geometry.isNotEmpty
import dittotrace.geometry.outline
import dittotrace.geometry.rotated
import dittotrace.geometry.subtract
import dittotrace.maths.rounded
import dittotrace.model.Layer
import kotlin.math.max
import kotlin.math.min

private const val MICROMETRE = 1000
private const val LEAST_SMOOTHING = 20_000
private const val SMALL_SMOOTHING = 40_000
private const val FINEST_LEVEL = 3

/** The least error of round corners is their length over this. */
private const val CORNER_STEPS = 20

private fun ZoneFrame.hatchOffset(zone: ZoneItem, layer: Layer): Point =
    zone.item.hatchOffsets[layer] ?: facts.board.setup.hatchOffsets[layer] ?: Point.ZERO

private fun PolygonSet.turned(angle: Angle): PolygonSet = if (angle.isZero) copy() else rotated(angle, Point.ZERO)

private fun square(center: Point, half: Int) =
    Polyline(PolygonSet(Box.ofCorners(center - Point(half, half), center + Point(half, half))).outline(0).points, closed = true)

/** Cuts the holes of a grid out of [fill]. No hole is cut that would leave something of [rings] on its own. */
internal fun ZoneFrame.hatch(zone: ZoneItem, layer: Layer, fill: PolygonSet, rings: PolygonSet) {
    val style = zone.item.style
    val hatch = style.hatch
    val step = max(hatch.width, style.minWidth + MICROMETRE) + hatch.gap
    val leastArea = (hatch.gap + style.minWidth).toDouble().let { it * it } * hatch.minHoleRatio
    val smoothing = (hatch.gap * hatch.smoothingValue / 2).rounded()
    val isSmooth = hatch.smoothing > 0 && smoothing > LEAST_SMOOTHING
    val error = if (isSmooth) smoothError(style, smoothing) else maxError
    val hole = if (isSmooth) smoothHole(style, smoothing, error) else hole(style)
    val inner = fill.copy()
    inner.forgetArcs()
    inner.deflate(max(hatch.width - style.minWidth, error * 2), CornerStyle.CHAMFERED, error)
    val outline = outlineOf(zone).copy()
    outline.deflate(style.minWidth, CornerStyle.CHAMFERED, error)
    inner.intersect(outline)

    val box = fill.turned(-hatch.angle).box
    val shift = hatchOffset(zone, layer).let { Point(it.x % step, it.y % step) }
    val turned = if (hatch.angle.isZero) hole else hole.rotated(hatch.angle, Point.ZERO)
    val holes = PolygonSet()
    for (x in box.left - box.left % step - step..box.right step step) {
        for (y in box.top - box.top % step - step..box.bottom step step) {
            holes.addOutline(turned.moved(Point(x, y).let { if (hatch.angle.isZero) it else it.rotated(hatch.angle) } + shift))
        }
    }
    holes.intersect(inner)
    holes.polygons.removeAll { it.outline.area < leastArea }
    if (rings.isNotEmpty()) holes.polygons.removeAll { polygon -> rings.polygons.any { polygon.outline.isAround(it.outline) } }
    fill.subtract(holes)
}

private fun hole(style: ZoneStyle): Polyline {
    val size = style.hatch.gap + style.minWidth
    return Polyline(listOf(Point.ZERO, Point(size, 0), Point(size, size), Point(0, size)), closed = true)
}

/** Whether holes of [style] have their corners cut straight, not round. */
private fun isCut(style: ZoneStyle, smoothing: Int) = style.hatch.smoothing == 1 || smoothing < SMALL_SMOOTHING

/** How far the corners of the holes go along their sides when smoothed. */
private fun cornerLength(style: ZoneStyle, smoothing: Int) = min(smoothing + style.minWidth / 2, style.hatch.gap / 2)

private fun ZoneFrame.smoothError(style: ZoneStyle, smoothing: Int): Int {
    val error = max(maxError * 2, cornerLength(style, smoothing) / CORNER_STEPS)
    return if (!isCut(style, smoothing) && style.hatch.smoothing >= FINEST_LEVEL) error / 2 else error
}

private fun smoothHole(style: ZoneStyle, smoothing: Int, error: Int): Polyline {
    val length = cornerLength(style, smoothing)
    val area = PolygonSet(hole(style)).let { if (isCut(style, smoothing)) it.chamfered(length) else it.filleted(length, error) }
    return area.outline(0).also { it.forgetArcs() }
}

private fun Polyline.isAround(ring: Polyline): Boolean =
    ring.isNotEmpty() && ring.box in box && contains(ring.box.center) && contains(ring[0]) && ring.crossings(this).isEmpty()

/** Puts a pattern of small pieces in place of [fill]. */
internal fun ZoneFrame.thieve(zone: ZoneItem, layer: Layer, fill: PolygonSet) {
    val pattern = zone.item.style.thieving
    val isGrid = pattern.pattern == Pattern.HATCH
    if (fill.isEmpty()) return
    if (pattern.gap <= 0 || (if (isGrid) pattern.lineWidth else pattern.size) <= 0) return fill.polygons.clear()
    val offset = hatchOffset(zone, layer).let { if (pattern.angle.isZero) it else it.rotated(-pattern.angle) }
    val turned = fill.turned(-pattern.angle)
    if (isGrid) cutGrid(zone.item.style, turned.box, offset, fill) else stamp(zone.item.style, turned, offset, fill)
}

private fun ZoneFrame.cutGrid(style: ZoneStyle, box: Box, offset: Point, fill: PolygonSet) {
    val pattern = style.thieving
    val half = (pattern.gap + style.minWidth) / 2
    val step = pattern.lineWidth + pattern.gap
    val inner = fill.copy()
    inner.deflate(pattern.lineWidth, CornerStyle.CHAMFERED, maxError)
    if (inner.isEmpty()) return
    val left = lastBefore(box.left + half, box.left - box.left % step + offset.x + step / 2, step)
    val top = lastBefore(box.top + half, box.top - box.top % step + offset.y + step / 2, step)
    val holes = PolygonSet()
    for (y in top..box.bottom + half * 2 step step) {
        for (x in left..box.right + half * 2 step step) {
            holes.addOutline(
                square(Point(x, y), half),
            )
        }
    }
    val cut = holes.turned(pattern.angle)
    cut.intersect(inner)
    fill.subtract(cut)
}

/** The last of the places a [step] apart, [start] or before it, that is not past [limit]. */
private fun lastBefore(limit: Int, start: Int, step: Int): Int = if (start >
    limit
) {
    start - (start - limit + step - 1) / step * step
} else {
    start
}

private fun ZoneFrame.stamp(style: ZoneStyle, turned: PolygonSet, offset: Point, fill: PolygonSet) {
    val pattern = style.thieving
    val box = turned.box
    val step = pattern.size + pattern.gap
    val radius = max(pattern.size / 2 - style.minWidth / 2, 1)
    val halfSide = max(pattern.size - style.minWidth, 1) / 2
    val isSquare = pattern.pattern == Pattern.SQUARES
    turned.deflate((if (isSquare) halfSide else radius) + 1, CornerStyle.CHAMFERED, maxError)
    val stamps = PolygonSet()
    fun stamp(center: Point) {
        if (isSquare) {
            stamps.addOutline(square(center, halfSide))
        } else {
            stamps.addCircle(center, radius, maxError, ErrorSide.OUTSIDE)
        }
    }
    if (turned.isNotEmpty()) {
        val inside = RowIndex(turned)
        val left = lastBefore(box.left, box.left - box.left % step + offset.x, step)
        val top = lastBefore(box.top, box.top - box.top % step + offset.y, step)
        for ((row, y) in (top..box.bottom + radius step step).withIndex()) {
            val shift = if (pattern.isStaggered && row % 2 == 1) step / 2 else 0
            for (x in left + shift..box.right + radius step step) if (inside.contains(Point(x, y), 0)) stamp(Point(x, y))
        }
    }
    fill.polygons.clear()
    fill.add(stamps.turned(pattern.angle))
}

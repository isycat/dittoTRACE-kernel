package dittotrace.board.zones

import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.ZoneJoin
import dittotrace.board.ZoneStyle
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Verdict
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.drawing.Figure
import dittotrace.geometry.Angle
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.addCircle
import dittotrace.geometry.addRing
import dittotrace.geometry.collides
import dittotrace.geometry.convexHull
import dittotrace.geometry.cos
import dittotrace.geometry.crosses
import dittotrace.geometry.crossings
import dittotrace.geometry.intersect
import dittotrace.geometry.outline
import dittotrace.geometry.resized
import dittotrace.geometry.rotated
import dittotrace.geometry.sin
import dittotrace.geometry.subtract
import dittotrace.geometry.unite
import dittotrace.maths.rounded
import dittotrace.model.Layer
import kotlin.math.max
import kotlin.math.min

/** A bridge from a pad to the copper about it. It is of use where [end] is on that copper. */
internal class Spoke(val outline: Polyline) {
    val end: Point get() = outline[END]

    private companion object {
        const val END = 3
    }
}

/** The pads and vias that a zone meets on one layer, by how it joins them, and the gaps about those that get spokes. */
internal class ThermalReliefs(private val frame: ZoneFrame, private val knockouts: Knockouts, val zone: ZoneItem, val layer: Layer) {
    /** Pads and vias that are joined by spokes. */
    val spoked = ArrayList<PlacedItem>()

    /** Pads that are not joined at all, though some are on the net of the zone. */
    val loose = ArrayList<PadItem>()

    /** Vias within the copper of a hatched zone. */
    val solid = ArrayList<ViaItem>()

    private val style = zone.item.style
    private val isHatched = style.mode == ZoneStyle.Mode.HATCH
    private val error = frame.maxError
    private val holes = PolygonSet()

    /** What tells the reliefs of two pads or vias apart. */
    private data class Key(val at: Point, val angle: Angle, val shape: PadShape, val net: Int, val gap: Int)

    /** Sorts the pads and vias, and cuts the gaps out of [fill]. */
    fun cut(fill: PolygonSet) {
        val seen = HashSet<Key>()
        frame.padTree.forEach(zone.box.inflated(frame.widest)) { sort(frame.pads[it], fill, seen) }
        loose.sortBy { it.key }
        if (isHatched) frame.facts.view.forEach(layer, zone.box.inflated(frame.widest)) { if (it is ViaItem) sort(it, seen) }
        spoked.sortBy { it.key }
        fill.subtract(holes)
    }

    private fun sort(pad: PadItem, fill: PolygonSet, seen: HashSet<Key>) {
        val hasBareHole = pad.item.kind == Pad.Kind.HOLE && pad.hole != null
        if (layer !in pad.layers && !hasBareHole) return
        if (!isJoined(pad) || frame.rings.isCleared(pad, layer)) {
            loose += pad
            return
        }
        if (zone.isTeardrop && !isHatched) return
        val asked = knockouts.judge.zoneJoin(pad, zone, layer).zoneJoin
        when (if (asked == ZoneJoin.SPOKES && !frame.rings.canHaveRing(pad, layer)) ZoneJoin.NONE else asked) {
            ZoneJoin.SPOKES -> if (fill.collides(pad.shape(layer), 0)) addRelief(pad, seen)
            ZoneJoin.NONE -> if (isHatched) loose += pad else knockouts.addLoosePad(zone, pad, layer, holes)
            else -> Unit
        }
    }

    private fun isJoined(pad: PadItem): Boolean =
        pad.net == zone.net && (zone.isTeardrop || (zone.net != 0 && !frame.rings.isPassed(pad, layer)))

    private fun addRelief(pad: PadItem, seen: HashSet<Key>) {
        val gap = gap(pad)
        val key = Key(pad.placed.at, pad.placed.angle, pad.item.stack.shape(layer), pad.net, gap)
        if (key.shape.kind != PadShape.Kind.CUSTOM && !seen.add(key)) return
        spoked += pad
        knockouts.addCopper(pad, layer, gap, holes)
    }

    private fun sort(via: ViaItem, seen: HashSet<Key>) {
        if (frame.rings.isCleared(via, layer)) return knockouts.addClearedHole(zone, via, holes)
        val isBare = frame.rings.isPassed(via, layer) || (via.item.stack.isRingOptional(layer) && !frame.rings.hasRing(via, layer))
        if (via.net != zone.net || isBare) return
        when (knockouts.judge.zoneJoin(via, zone, layer).zoneJoin) {
            ZoneJoin.NONE -> Unit
            ZoneJoin.SPOKES -> {
                val gap = gap(via)
                if (gap <= 0 || !seen.add(Key(via.item.at, Angle.ZERO, via.item.stack.shape(layer), via.net, gap))) return
                spoked += via
                knockouts.addCopper(via, layer, gap, holes)
            }
            else -> solid += via
        }
    }

    private fun gap(item: PlacedItem): Int =
        knockouts.judge.verdict(ConstraintKind.THERMAL_GAP, item, zone, layer).let { if (it.hasLeast) it.least else 0 }

    private val Verdict.best: Int get() = if (hasWanted) {
        wanted
    } else if (hasLeast) {
        least
    } else {
        0
    }

    /** How wide the spokes of [item] are, or 0 where they would be narrower than the copper may be. */
    private fun spokeWidth(item: PlacedItem, isLimited: Boolean): Int {
        val verdict = knockouts.judge.verdict(ConstraintKind.SPOKE_WIDTH, item, zone, layer)
        var width = verdict.best
        if (isLimited && item is PadItem) {
            if (verdict.hasLeast) width = max(width, verdict.least)
            if (verdict.hasMost) width = min(width, verdict.most)
        }
        width = min(width, if (item is ViaItem) item.item.width(layer) else (item as PadItem).placed.size(layer).let { min(it.x, it.y) })
        return if (width < style.minWidth) 0 else width
    }

    fun spokes(): List<Spoke> {
        val spokes = ArrayList<Spoke>()
        val reach = zone.box.inflated(max(frame.widestRule, style.clearance))
        for (item in spoked) {
            val width = spokeWidth(item, isLimited = true)
            if (width == 0 || layer !in item.layers) continue
            val gap = gap(item) + error
            if (!item.box.inflated(gap).intersects(reach)) continue
            if (item is PadItem && item.item.stack.shape(layer).hasGuides) {
                addGuidedSpokes(item, gap, width / 2, spokes)
            } else {
                addSpokes(item, gap, width / 2, spokes)
            }
        }
        return spokes
    }

    private val PadShape.hasGuides: Boolean get() = kind == PadShape.Kind.CUSTOM &&
        primitives.any { it.isGuide && it.figure is Figure.Segment }

    /** Adds four spokes at right angles that reach half a line past the gap. */
    private fun addSpokes(item: PlacedItem, gap: Int, halfWidth: Int, spokes: MutableList<Spoke>) {
        val relief: PolygonSet
        val turn: Angle
        val place: Point
        val first: Angle
        if (item is PadItem) {
            relief = item.placed.upright(layer).area(layer, gap, error, ErrorSide.OUTSIDE)
            if (item.item.isHullInZones) {
                relief.convexHull().let {
                    relief.polygons.clear()
                    relief.addOutline(Polyline(it, closed = true))
                }
            }
            turn = item.placed.angle
            place = item.placed.center(layer)
            first = item.item.stack.shape(layer).spokeAngle
        } else {
            val via = (item as ViaItem).item
            relief = PolygonSet().also { it.addCircle(Point.ZERO, via.width(layer) / 2 + gap, error, ErrorSide.OUTSIDE) }
            turn = Angle.ZERO
            place = via.at
            first = Angle.ZERO
        }
        val center = relief.box.center
        val reach = max(relief.box.width, relief.box.height).toInt()
        val past = (if (isHatched) style.hatch.width else style.minWidth) / 2
        for (quarter in QUARTERS) {
            val angle = quarter + first
            val ray = Point((reach * angle.cos()).rounded(), (reach * angle.sin()).rounded())
            val line = Segment(center, center + ray)
            val length = relief.polygons.maxOf { polygon -> polygon.outline.crossings(line).maxOfOrNull { (it.at - center).length } ?: 0 }
            if (length == 0) continue
            val end = ray.resized(length + past)
            val side = end.perpendicular.resized(halfWidth)
            val corners = listOf(center + side, center - side, center + end - side, center + end, center + end + side)
            spokes += Spoke(Polyline(corners.map { it.rotated(turn) + place }, closed = true))
        }
    }

    /** Adds the spokes that a custom pad says itself, by lines from the pad through its edge. */
    private fun addGuidedSpokes(pad: PadItem, gap: Int, halfWidth: Int, spokes: MutableList<Spoke>) {
        val copper = pad.placed.area(layer, 0, error, ErrorSide.OUTSIDE)
        val relief = pad.placed.area(layer, gap, error, ErrorSide.OUTSIDE).polygons.firstOrNull()?.outline ?: return
        for (guide in pad.item.stack.shape(layer).primitives) {
            val figure = guide.figure
            if (!guide.isGuide || figure !is Figure.Segment) continue
            val a = figure.start.rotated(pad.placed.angle) + pad.placed.center(layer)
            val b = figure.end.rotated(pad.placed.angle) + pad.placed.center(layer)
            val line = when {
                copper.polygons.any { it.contains(a) } -> Segment(a, b)
                copper.polygons.any { it.contains(b) } -> Segment(b, a)
                else -> null
            }
            line?.let { guidedSpoke(it, copper.outline(0), relief, halfWidth) }?.let { spokes += it }
        }
    }

    /** The spoke along [line] from inside [edge] to [relief]; null where one of its sides does not lead from one to the other. */
    private fun guidedSpoke(line: Segment, edge: Polyline, relief: Polyline, halfWidth: Int): Spoke? {
        fun trimmed(line: Segment): Segment? =
            if (edge.crosses(line)) relief.crossings(line).firstOrNull()?.let { Segment(line.a, it.at) } else null
        val middle = trimmed(line) ?: return null
        val along = (middle.b - middle.a).resized(halfWidth)
        val side = along.perpendicular.resized(halfWidth)
        val left = trimmed(Segment(middle.a - along - side, middle.b + along - side))
        val right = trimmed(Segment(middle.a - along + side, middle.b + along + side))
        if (left == null || right == null) return null
        val past = along.resized(style.minWidth)
        val corners = listOf(middle.a + side, middle.a - side, left.b + past, middle.b + past, right.b + past)
        return Spoke(Polyline(corners, closed = true))
    }

    /** Adds a ring about each relief to [fill], so that the lines of a hatched zone have something to end at, and gives the rings. */
    fun addRings(outline: PolygonSet, fill: PolygonSet): PolygonSet {
        val rings = PolygonSet()
        for (item in spoked) {
            val width = spokeWidth(item, isLimited = false)
            if (width == 0 || layer !in item.layers) continue
            val ring = ring(item, gap(item), width)
            ring.intersect(outline)
            rings.add(ring)
        }
        fill.unite(rings)
        rings.unite(PolygonSet())
        return rings
    }

    private fun ring(item: PlacedItem, gap: Int, width: Int): PolygonSet {
        val ring = PolygonSet()
        if (item is PadItem && !item.item.stack.shape(layer).isRound) {
            item.addTo(ring, layer, gap + width, error, ErrorSide.OUTSIDE)
            ring.subtract(PolygonSet().also { item.addTo(it, layer, gap, error, ErrorSide.OUTSIDE) })
        } else {
            val center = if (item is PadItem) item.placed.center(layer) else item.place
            val size = if (item is PadItem) item.placed.size(layer).let { max(it.x, it.y) } else (item as ViaItem).item.width(layer)
            ring.addRing(center, size / 2 + gap + width / 2, width, error, ErrorSide.OUTSIDE)
        }
        return ring
    }

    private companion object {
        val QUARTERS = listOf(Angle.ZERO, Angle.QUARTER, Angle.HALF, Angle.THREE_QUARTER)
    }
}

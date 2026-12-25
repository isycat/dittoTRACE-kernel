package dittotrace.board.zones

import dittotrace.board.ZoneStyle
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.TextForm
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.Box
import dittotrace.geometry.BoxTree
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.RowIndex
import dittotrace.geometry.addCircle
import dittotrace.geometry.collides
import dittotrace.geometry.deflate
import dittotrace.geometry.fracture
import dittotrace.geometry.inflate
import dittotrace.geometry.intersect
import dittotrace.geometry.simplify
import dittotrace.geometry.subtract
import dittotrace.geometry.unite
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.work.StopSign
import kotlin.math.max

/** The fill of a zone on a layer, null where it has none. */
internal typealias Fills = (Pair<ZoneItem, Layer>) -> PolygonSet?

/** How far the fill of a zone on one layer has come. */
internal sealed interface Step

/** A fill that waits for those of the zones that go first. */
internal class Started(
    val zone: ZoneItem,
    val layer: Layer,
    val outline: ZoneFrame.Smoothed,
    val fill: PolygonSet,
    val holes: PolygonSet,
    val rings: PolygonSet,
    val reliefs: ThermalReliefs,
    val spokes: List<Spoke>,
) : Step {
    /** The fill of a hatched zone before the holes of the grid were cut. */
    var solid = PolygonSet()
}

/** The fill of a zone on one layer, and what it takes to fit it anew to zones that go first without starting over. */
internal class Pour(
    val zone: ZoneItem,
    val layer: Layer,
    val fill: PolygonSet,
    /** The fill before other zones were cut out. */
    val whole: PolygonSet = fill,
    /** The strip of the zones of the same net that the fill goes on into. */
    val apron: PolygonSet = PolygonSet(),
    /** Spokes that ended where another zone may be, and the copper that they would be. */
    val spokes: List<Spoke> = emptyList(),
    val spokeCopper: PolygonSet = PolygonSet(),
    /** The fill of a hatched zone before the holes of the grid were cut. */
    val solid: PolygonSet = PolygonSet(),
    /** The space of the other nets that was cut out, a number for each fill that it is made of, and what that left. */
    val others: PolygonSet = PolygonSet(),
    val othersCause: List<Long> = emptyList(),
    val cut: PolygonSet = fill,
) : Step

/** A [fill] made anew, and numbers for the fills that it keeps off, which are the same as long as those are. */
internal class Fitted(val fill: PolygonSet, val cause: Pair<List<Long>, List<Long>>)

/** The fills of other nets that go first, with the space about each. */
private class Others(val gaps: List<Pair<PolygonSet, Int>>) {
    val cause: List<Long> = gaps.map { it.first.contentHash() }

    fun space(error: Int): PolygonSet {
        val space = PolygonSet()
        for ((fill, gap) in gaps) space.add(fill.grown(gap + MARGIN + error, error))
        return space
    }
}

/** Fills zones, one layer at a time. Each thread needs its own. */
internal class Pourer(private val frame: ZoneFrame, private val stop: StopSign) {
    private val knockouts = Knockouts(frame, Judge(frame.book) { it.item.isFilled && it !in frame.poured })
    private val error = frame.maxError

    /** Half the least width of [zone], a bit less so that copper of just that width stays; 0 where it is not worth it. */
    private fun halfWidth(zone: ZoneItem): Int = (zone.item.style.minWidth / 2 - SPARE).let { if (it > SPARE) it else 0 }

    /** Does as much of the fill of [zone] on [layer] as other zones have no part in. Of those only the teardrops must be [filled]. */
    fun start(zone: ZoneItem, layer: Layer, filled: Fills): Step {
        stop.check()
        val outline = frame.smoothed(zone, layer)
        if (!zone.item.isOnCopper) return Pour(zone, layer, pourOther(zone, layer, outline.withApron))
        val fill = outline.withApron.copy()
        val reliefs = ThermalReliefs(frame, knockouts, zone, layer).also { it.cut(fill) }
        val rings = if (zone.item.style.mode == ZoneStyle.Mode.HATCH) reliefs.addRings(outline.withApron, fill) else PolygonSet()
        stop.check()
        val holes = knockouts.clearances(zone, layer, reliefs.loose, filled)
        val started = Started(zone, layer, outline, fill, holes, rings, reliefs, reliefs.spokes())
        if (started.spokes.isEmpty()) cut(started)
        return started
    }

    /** Ends what [start] began, with room for the fills that [filled] gives for the zones that go first. */
    fun finish(step: Step, filled: Fills): Pour {
        if (step !is Started) return step as Pour
        stop.check()
        val zone = step.zone
        val holes = step.holes
        val before = zonesBefore(zone, step.layer, filled)
        val others = before.space(error).also { it.simplify() }
        var rejected = emptyList<Spoke>()
        if (step.spokes.isNotEmpty()) {
            val isSolid = zone.item.style.mode == ZoneStyle.Mode.SOLID
            rejected = addSpokes(step.fill, step.spokes, holes, others, halfWidth(zone), keepRejected = isSolid)
            cut(step)
        }
        val copper = PolygonSet()
        for (spoke in rejected) copper.addOutline(spoke.outline.copy())
        if (rejected.isNotEmpty()) {
            copper.intersect(step.outline.area)
            copper.subtract(holes)
        }
        val apron = step.outline.withApron.copy()
        apron.subtract(step.outline.area)
        apron.subtract(holes)
        val cut = step.fill.copy()
        if (others.isNotEmpty()) {
            cut.subtract(others)
            prune(zone, cut, apron.copy().also { it.subtract(others) })
        }
        val fill = withoutOwn(zone, step.layer, cut)
        return Pour(zone, step.layer, fill, step.fill, apron, rejected, copper, step.solid, others, before.cause, cut)
    }

    /** Cuts the holes and all that is too narrow out of the fill. */
    private fun cut(started: Started) {
        val zone = started.zone
        val layer = started.layer
        val outline = started.outline
        val fill = started.fill
        val holes = started.holes
        val rings = started.rings
        val style = zone.item.style
        val half = halfWidth(zone)
        fill.subtract(holes)
        if (half > 0) {
            fill.deflate(half, CornerStyle.CHAMFERED, error)
            rings.deflate(half, CornerStyle.CHAMFERED, error)
        }
        fill.dropSmallerThan(style.minWidth)
        stop.check()
        when (style.mode) {
            ZoneStyle.Mode.HATCH -> {
                started.solid = fill.copy().also {
                    if (half > 0) it.inflate(half, CornerStyle.ROUNDED, error, mergeTouching = true)
                    it.intersect(outline.area)
                    it.subtract(holes)
                }
                frame.hatch(zone, layer, fill, ringsToKeep(rings, holes, started.reliefs.solid, layer, outline.withApron))
            }
            ZoneStyle.Mode.THIEVING -> frame.thieve(zone, layer, fill)
            ZoneStyle.Mode.SOLID -> {
                val asked = knockouts.judge.verdict(ConstraintKind.CONNECTION_WIDTH, zone, null, layer)
                fill.fracture()
                joinNearby(fill, style.minWidth, holes, max(style.minWidth, if (asked.hasLeast) asked.least else 0))
            }
        }
        if (half > 0) fill.inflate(half, CornerStyle.ROUNDED, error, mergeTouching = true)
        fill.unite(rings)
        for (item in started.reliefs.spoked) if (item is PadItem) knockouts.addHole(item, holes)
        fill.intersect(outline.area)
        fill.subtract(holes)
    }

    /** What is left of [cut] outside the zones of the same net that go first. */
    private fun withoutOwn(zone: ZoneItem, layer: Layer, cut: PolygonSet): PolygonSet {
        val fill = cut.copy()
        val own = PolygonSet()
        for (other in frame.zonesOn(layer)) {
            val goesFirst = other.net == zone.net && other.item.priority > zone.item.priority && !other.isTeardrop
            if (goesFirst && other.box.intersects(zone.box)) own.add(frame.outlineOf(other))
        }
        if (own.isNotEmpty()) fill.subtract(own)
        return fill.also(::fracture)
    }

    private fun fracture(fill: PolygonSet) {
        fill.polygons.removeAll { it.outline.area < error.toDouble() * error }
        fill.fracture()
    }

    private fun zonesBefore(zone: ZoneItem, layer: Layer, filled: Fills): Others {
        val gaps = ArrayList<Pair<PolygonSet, Int>>()
        for (other in frame.zonesOn(layer)) {
            if (other.isTeardrop || !frame.hasToAvoid(zone, other)) continue
            val gap = knockouts.zoneGap(zone, other, layer)
            if (gap >= 0) filled(other to layer)?.takeIf { it.isNotEmpty() }?.let { gaps += it to gap }
        }
        return Others(gaps)
    }

    /** Adds the spokes that end on copper, or that meet another one, and gives those that end where another zone is. */
    private fun addSpokes(
        fill: PolygonSet,
        spokes: List<Spoke>,
        holes: PolygonSet,
        others: PolygonSet,
        half: Int,
        keepRejected: Boolean,
    ): List<Spoke> {
        if (spokes.isEmpty()) return emptyList()
        val copper = fill.copy()
        copper.subtract(holes)
        copper.subtract(others)
        if (half > 0) {
            copper.deflate(half, CornerStyle.CHAMFERED, error)
            copper.inflate(half, CornerStyle.CHAMFERED, error)
        }
        val index = RowIndex(copper)
        val tree = BoxTree.of(spokes.map { it.outline.box })
        return spokes.filter { spoke ->
            var isOfUse = index.contains(spoke.end, 1)
            if (!isOfUse) {
                tree.forEach(Box.ofCorners(spoke.end, spoke.end).inflated(1)) {
                    val other = spokes[it]
                    if (other !== spoke && other.outline.contains(spoke.end, 1) && spoke.outline.contains(other.end, 1)) isOfUse = true
                }
            }
            if (isOfUse) fill.addOutline(spoke.outline.copy())
            !isOfUse && keepRejected && others.isNotEmpty() && spoke.end in others.box
        }
    }

    private fun ringsToKeep(rings: PolygonSet, holes: PolygonSet, vias: List<ViaItem>, layer: Layer, outline: PolygonSet): PolygonSet {
        val kept = rings.copy()
        kept.add(holes)
        val discs = PolygonSet()
        for (via in vias) discs.addCircle(via.item.at, via.item.width(layer) / 2, error, ErrorSide.OUTSIDE)
        discs.intersect(outline)
        kept.add(discs)
        kept.simplify()
        return kept
    }

    /**
     * Joins corners of [fill] that are nearer to each other than [distance], so that no neck between them is lost when the fill is
     * widened again. Where there is a hole on both sides of the neck, that is closed to a [width] in place of it.
     */
    private fun joinNearby(fill: PolygonSet, distance: Int, holes: PolygonSet? = null, width: Int = 0) {
        if (fill.isEmpty()) return
        val pairs = NearbyCorners(fill, distance).find()
        if (pairs.isEmpty()) return
        val halfNeck = (distance / 2.0).rounded() - TOLERANCE - error - MARGIN
        val index = if (holes != null && halfNeck > 0) RowIndex(holes) else null
        val added = HashMap<Int, HashMap<Int, ArrayList<Point>>>()
        for (pair in pairs) {
            val a = fill.outline(pair.outline)[pair.corner]
            val b = fill.outline(pair.otherOutline)[pair.otherCorner]
            val middle = a + (b - a) / 2
            val across = (b - a).perpendicular.resized(halfNeck)
            if (index != null && index.contains(middle + across, 0) && index.contains(middle - across, 0)) {
                holes?.addCircle(middle, (distance + width) / 2, error, ErrorSide.OUTSIDE)
            } else {
                val points = added.getOrPut(pair.outline) { HashMap() }.getOrPut(pair.corner) { ArrayList() }
                points += a
                points += b
            }
        }
        for ((number, points) in added) {
            val old = fill.outline(number)
            val line = Polyline(emptyList(), closed = true)
            for (i in old.points.indices) {
                line.add(old[i], allowDuplicate = true)
                points[i]?.asReversed()?.forEach { line.add(it, allowDuplicate = true) }
            }
            fill.polygons[number].contours[0] = line
        }
    }

    /** Takes away what is narrower than [zone] allows, now that other zones were cut out of its fill. */
    private fun prune(zone: ZoneItem, fill: PolygonSet, apron: PolygonSet) {
        val half = halfWidth(zone)
        if (half == 0) return
        val old = fill.copy()
        if (apron.isNotEmpty()) {
            apron.inflate(SPARE, CornerStyle.ROUNDED, error)
            fill.unite(apron)
        }
        fill.deflate(half, CornerStyle.CHAMFERED, error)
        fill.fracture()
        joinNearby(fill, zone.item.style.minWidth)
        fill.dropSmallerThan(zone.item.style.minWidth)
        fill.inflate(half, CornerStyle.ROUNDED, error, mergeTouching = true)
        fill.intersect(old)
    }

    private fun PolygonSet.dropSmallerThan(size: Int) {
        polygons.removeAll { polygon -> polygon.outline.box.let { max(it.width, it.height) < size } }
    }

    /** What [Pour.whole] comes to between the [fills] that go first as they are now; the [last] one if those are the same as for that. */
    fun refit(pour: Pour, fills: Map<Pair<ZoneItem, Layer>, PolygonSet>, last: Fitted?): Fitted {
        stop.check()
        val zone = pour.zone
        val layer = pour.layer
        val gaps = ArrayList<Pair<PolygonSet, Int>>()
        val own = PolygonSet()
        val ownCause = ArrayList<Long>()
        val reach = zone.box.inflated(frame.widest + MARGIN)
        for (other in frame.zonesOn(layer)) {
            if (other === zone || other.isRuleArea || other.isTeardrop || !other.isBefore(zone)) continue
            val copper = fills[other to layer]?.takeIf { it.isNotEmpty() } ?: continue
            if (other.net != zone.net) {
                val gap = if (frame.hasToAvoid(zone, other)) knockouts.zoneGap(zone, other, layer) else -1
                if (gap >= 0) gaps += copper to gap
            } else if (other.item.priority != zone.item.priority && other.box.intersects(reach)) {
                val area = if (other.item.style.mode == ZoneStyle.Mode.HATCH) frame.outlineOf(other) else copper
                own.add(area)
                ownCause += area.contentHash()
            }
        }
        val before = Others(gaps)
        val cause = before.cause to ownCause
        if (last?.cause == cause) return last
        val isHatched = zone.item.style.mode == ZoneStyle.Mode.HATCH
        val isKnown = !isHatched && before.cause == pour.othersCause
        val others = if (isKnown) pour.others else before.space(error)
        val landed = landed(pour, others)
        val fill: PolygonSet
        if (isKnown && landed.isEmpty()) {
            fill = pour.cut.copy()
        } else {
            fill = pour.whole.copy()
            if (landed.isNotEmpty()) fill.unite(landed)
            fill.subtract(others)
            if (landed.isNotEmpty() || others.isNotEmpty()) prune(zone, fill, pour.apron.copy().also { it.subtract(others) })
        }
        fill.subtract(own)
        if (isHatched) {
            others.add(own)
            if (pour.solid.isNotEmpty() && others.isNotEmpty()) {
                val border = others.grown(zone.item.style.minWidth, error)
                border.subtract(others)
                border.intersect(pour.solid)
                fill.unite(border)
            }
        }
        fracture(fill)
        return Fitted(fill, cause)
    }

    /** The copper of the spokes that end on the fill after all, now that the zones that go first have come to be [others]. */
    private fun landed(pour: Pour, others: PolygonSet): PolygonSet {
        val landed = PolygonSet()
        for (spoke in pour.spokes) {
            val isOnCopper = pour.whole.polygons.any { it.contains(spoke.end, 1) }
            if (isOnCopper && !others.collides(spoke.end, pour.zone.item.style.minWidth / 2)) landed.addOutline(spoke.outline.copy())
        }
        if (landed.isNotEmpty()) landed.intersect(pour.spokeCopper)
        return landed
    }

    /** Fills a zone that is not copper: it only keeps off texts that are cut out and off areas without fills. */
    private fun pourOther(zone: ZoneItem, layer: Layer, outline: PolygonSet): PolygonSet {
        val style = zone.item.style
        val holes = PolygonSet()
        frame.facts.view.forEach(layer, zone.box) { item ->
            val isCutOut = item is DrawnItem && (item.form as? TextForm)?.isKnockout == true
            if (isCutOut) knockouts.addDrawing(item, layer, 0, isThin = true, holes)
        }
        knockouts.addKeepouts(zone, layer, holes)
        val fill = outline.copy()
        fill.subtract(holes)
        val half = style.minWidth / 2 - SPARE
        fill.deflate(half, CornerStyle.CHAMFERED, error)
        when (style.mode) {
            ZoneStyle.Mode.HATCH -> frame.hatch(zone, layer, fill, PolygonSet())
            ZoneStyle.Mode.THIEVING -> frame.thieve(zone, layer, fill)
            ZoneStyle.Mode.SOLID -> Unit
        }
        if (half > SPARE) fill.inflate(half, CornerStyle.ROUNDED, error)
        fill.fracture()
        return fill
    }

    private companion object {
        const val SPARE = 1000
    }
}

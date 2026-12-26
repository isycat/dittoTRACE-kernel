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
import dittotrace.geometry.add
import dittotrace.geometry.addCircle
import dittotrace.geometry.collides
import dittotrace.geometry.contentHash
import dittotrace.geometry.deflate
import dittotrace.geometry.fracture
import dittotrace.geometry.inflate
import dittotrace.geometry.intersect
import dittotrace.geometry.outline
import dittotrace.geometry.resized
import dittotrace.geometry.simplify
import dittotrace.geometry.subtract
import dittotrace.geometry.unite
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.work.StopSign
import dittotrace.work.forEachInParallel
import dittotrace.work.mapInParallel
import kotlin.math.max

/** The fill of a zone on a layer, null where it has none. */
internal typealias Fills = (Pair<ZoneItem, Layer>) -> PolygonSet?

/** How far the fill of a zone on one layer has come. */
internal sealed interface Step

/** A fill that waits for those of the zones that go first. */
internal class Started(
    val outline: ZoneFrame.Smoothed,
    val reliefs: ThermalReliefs,
    val fill: PolygonSet,
    val rings: PolygonSet,
    val holes: PolygonSet,
) : Step {
    val zone: ZoneItem get() = reliefs.zone
    val layer: Layer get() = reliefs.layer
    val spokes: List<Spoke> = reliefs.spokes()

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
    /** Spokes that ended where another zone may be, and the copper that they would be. */
    val spokes: List<Spoke> = emptyList(),
    val spokeCopper: PolygonSet = PolygonSet(),
    /** The fill of a hatched zone before the holes of the grid were cut. */
    val solid: PolygonSet = PolygonSet(),
    /** The space of the other nets that was cut out, a number for each fill that it is made of, and what that left. */
    val others: PolygonSet = PolygonSet(),
    val othersCause: List<Long> = emptyList(),
    val cut: PolygonSet = fill,
    /** Whether [fill] is all of [cut], for want of zones of the same net that go first. */
    val isAll: Boolean = false,
    findApron: () -> PolygonSet = ::PolygonSet,
) : Step {
    /** The strip of the zones of the same net that the fill goes on into. Only a fill that other zones cut into needs it. */
    val apron: PolygonSet by lazy(findApron)
}

/** A [fill] made anew, and numbers for the fills that it keeps off, which are the same as long as those are. */
internal class Fitted(val fill: PolygonSet, val cause: Pair<List<Long>, List<Long>>)

/** The fills of other nets that go first, with the space about each. */
private class Others(val gaps: List<Pair<PolygonSet, Int>>) {
    val cause: List<Long> = gaps.map { it.first.contentHash() }

    fun space(error: Int): PolygonSet {
        val space = PolygonSet()
        for (part in mapInParallel(gaps.size) { i ->
            gaps[i].let { (fill, gap) -> fill.grown(gap + MARGIN + error, error) }
        }) {
            space.add(part)
        }
        return space
    }
}

/** What the zones that go first take from the fill of a zone: the space about those of [others], and [own], which is of its net. */
private class Before(val others: Others, val own: PolygonSet, ownCause: List<Long>) {
    val cause = others.cause to ownCause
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
        val started = Started(outline, reliefs, fill, rings, knockouts.clearances(zone, layer, reliefs.loose, filled))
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
            val useless = addSpokes(step, others, halfWidth(zone))
            if (isSolid && others.isNotEmpty()) rejected = useless.filter { it.end in others.box }
            cut(step)
        }
        val copper = PolygonSet()
        for (spoke in rejected) copper.addOutline(spoke.outline.copy())
        if (rejected.isNotEmpty()) {
            copper.intersect(step.outline.area)
            copper.subtract(holes)
        }
        val apron by lazy {
            step.outline.withApron.copy().also {
                it.subtract(step.outline.area)
                it.subtract(holes)
            }
        }
        val cut = step.fill.copy()
        if (others.isNotEmpty()) {
            val rest = cutBoth(cut, apron, others)
            prune(zone, cut, rest)
        }
        val own = ownBefore(zone, step.layer)
        val fill = cut.copy()
        fill.cutOut(own)
        fracture(fill)
        return Pour(zone, step.layer, fill, step.fill, rejected, copper, step.solid, others, before.cause, cut, own.isEmpty()) { apron }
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

    /** The zones of the same net that go first. */
    private fun ownBefore(zone: ZoneItem, layer: Layer): PolygonSet {
        val own = PolygonSet()
        for (other in frame.zonesOn(layer)) {
            val goesFirst = other.net == zone.net && other.item.priority > zone.item.priority && !other.isTeardrop
            if (goesFirst && other.box.intersects(zone.box)) own.add(frame.outlineOf(other))
        }
        return own
    }

    private fun fracture(fill: PolygonSet) {
        fill.polygons.removeAll { it.outline.area < error.toDouble() * error }
        fill.fracture()
    }

    private fun zonesBefore(zone: ZoneItem, layer: Layer, filled: Fills): Others {
        val gaps = ArrayList<Pair<PolygonSet, Int>>()
        for (other in frame.zonesOn(layer)) {
            val gap = (if (other.isTeardrop) null else gapTo(zone, other, layer)) ?: continue
            filled(other to layer)?.takeIf { it.isNotEmpty() }?.let { gaps += it to gap }
        }
        return Others(gaps)
    }

    /** How far [zone] has to keep off the fill of [other]; null where it does not. */
    private fun gapTo(zone: ZoneItem, other: ZoneItem, layer: Layer): Int? =
        if (frame.hasToAvoid(zone, other)) knockouts.zoneGap(zone, other, layer).takeIf { it >= 0 } else null

    /** Adds the spokes that end on copper, or that meet another one, to the fill, and gives the rest. */
    private fun addSpokes(started: Started, others: PolygonSet, half: Int): List<Spoke> {
        val fill = started.fill
        val spokes = started.spokes
        if (spokes.isEmpty()) return emptyList()
        val ends = spokes.map { it.end }
        val isOnCopper = SpokeEnds(fill, started.holes, others, half, error).areOnCopper(ends)
        val tree = BoxTree.of(spokes.map { it.outline.box })
        return spokes.filterIndexed { i, spoke ->
            var isOfUse = isOnCopper[i]
            if (!isOfUse) {
                tree.forEach(Box.ofCorners(spoke.end, spoke.end).inflated(1)) {
                    val other = spokes[it]
                    if (other !== spoke && other.outline.contains(spoke.end, 1) && spoke.outline.contains(other.end, 1)) isOfUse = true
                }
            }
            if (isOfUse) fill.addOutline(spoke.outline.copy())
            !isOfUse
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
        val before = zonesBefore(pour, fills)
        if (last?.cause == before.cause) return last
        val zone = pour.zone
        val isHatched = zone.item.style.mode == ZoneStyle.Mode.HATCH
        val isKnown = !isHatched && before.others.cause == pour.othersCause
        val others = if (isKnown) pour.others else before.others.space(error)
        val landed = landed(pour, others)
        if (landed.isEmpty() && isAsPoured(pour, before, others)) return Fitted(pour.fill, before.cause)
        val fill: PolygonSet
        if (isKnown && landed.isEmpty()) {
            fill = pour.cut.copy()
        } else {
            fill = pour.whole.copy()
            if (landed.isNotEmpty()) fill.unite(landed)
            val rest = cutBoth(fill, pour.apron, others)
            if (landed.isNotEmpty() || others.isNotEmpty()) prune(zone, fill, rest)
        }
        fill.cutOut(before.own)
        if (isHatched) {
            others.add(before.own)
            addBorder(pour, others, fill)
        }
        fracture(fill)
        return Fitted(fill, before.cause)
    }

    /** Whether nothing cuts into the fill but what did when it was poured. */
    private fun isAsPoured(pour: Pour, before: Before, others: PolygonSet): Boolean {
        val isSame = pour.isAll && before.own.isEmpty() && before.others.cause == pour.othersCause
        // The grid of a hatched zone gets a border where others cut it.
        return isSame && (pour.zone.item.style.mode != ZoneStyle.Mode.HATCH || others.isEmpty())
    }

    /** Closes the grid of a hatched zone where [others] cut it. */
    private fun addBorder(pour: Pour, others: PolygonSet, fill: PolygonSet) {
        if (pour.solid.isEmpty() || others.isEmpty()) return
        val border = others.grown(pour.zone.item.style.minWidth, error)
        border.subtract(others)
        border.intersect(pour.solid)
        fill.unite(border)
    }

    /** Cuts [others] out of [fill] and gives what they leave of [apron]. */
    private fun cutBoth(fill: PolygonSet, apron: PolygonSet, others: PolygonSet): PolygonSet {
        val rest = apron.copy()
        forEachInParallel(2) { (if (it == 0) fill else rest).cutOut(others) }
        return rest
    }

    private fun PolygonSet.cutOut(other: PolygonSet) {
        if (other.isNotEmpty()) subtract(other)
    }

    private fun zonesBefore(pour: Pour, fills: Map<Pair<ZoneItem, Layer>, PolygonSet>): Before {
        val zone = pour.zone
        val layer = pour.layer
        val gaps = ArrayList<Pair<PolygonSet, Int>>()
        val own = PolygonSet()
        val ownCause = ArrayList<Long>()
        val reach = zone.box.inflated(frame.widest + MARGIN)
        for (other in frame.zonesOn(layer)) {
            val isPlain = other !== zone && !other.isRuleArea && !other.isTeardrop
            val copper = if (isPlain && other.isBefore(zone)) fills[other to layer] else null
            if (copper == null || copper.isEmpty()) continue
            if (other.net != zone.net) {
                gapTo(zone, other, layer)?.let { gaps += copper to it }
            } else if (other.item.priority != zone.item.priority && other.box.intersects(reach)) {
                val area = if (other.item.style.mode == ZoneStyle.Mode.HATCH) frame.outlineOf(other) else copper
                own.add(area)
                ownCause += area.contentHash()
            }
        }
        return Before(Others(gaps), own, ownCause)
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

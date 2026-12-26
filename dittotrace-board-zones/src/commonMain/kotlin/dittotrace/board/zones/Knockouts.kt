package dittotrace.board.zones

import dittotrace.board.BoardPicture
import dittotrace.board.ItemKey
import dittotrace.board.Pad
import dittotrace.board.ReferencePoint
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.board.tieGroups
import dittotrace.board.view.BarcodeForm
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.GraphicForm
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TextForm
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.drawing.addTo
import dittotrace.geometry.Box
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.addCircle
import dittotrace.geometry.collides
import dittotrace.geometry.convexHull
import dittotrace.geometry.fracture
import dittotrace.geometry.inflate
import dittotrace.geometry.simplify
import dittotrace.model.Layer
import dittotrace.work.mapInParallel
import kotlin.math.max

/** This with everything that is less than [amount] away. */
internal fun PolygonSet.grown(amount: Int, error: Int): PolygonSet = copy().also { it.inflate(amount, CornerStyle.ROUNDED, error) }

/** Shapes that are still to be added to a set, in their order. */
private typealias Shapes = MutableList<(PolygonSet) -> Unit>

/** Cuts what the copper of zones keeps off. It asks a [judge] of its own, so each thread needs its own. */
internal class Knockouts(private val frame: ZoneFrame, val judge: Judge) {
    private val rings = frame.rings
    private val error = frame.maxError

    /** The least that the rules of a [kind] ask for, or -1 where there is none. */
    private fun gap(kind: ConstraintKind, a: PlacedItem, b: PlacedItem, layer: Layer): Int {
        val verdict = judge.verdict(kind, a, b, layer)
        return if (verdict.hasLeast) {
            verdict.least
        } else if (verdict.isEmpty && kind != ConstraintKind.CLEARANCE) {
            NONE
        } else {
            0
        }
    }

    private fun physicalGap(zone: ZoneItem, item: PlacedItem, layer: Layer): Int =
        if (!frame.isUserRuled(ConstraintKind.PHYSICAL_CLEARANCE) && (item as? DrawnItem)?.form !is BarcodeForm) {
            NONE
        } else {
            gap(ConstraintKind.PHYSICAL_CLEARANCE, zone, item, layer)
        }

    private fun physicalHoleGap(zone: ZoneItem, item: PlacedItem, layer: Layer): Int =
        if (frame.isUserRuled(ConstraintKind.PHYSICAL_HOLE_CLEARANCE)) {
            gap(ConstraintKind.PHYSICAL_HOLE_CLEARANCE, zone, item, layer)
        } else {
            NONE
        }

    /** Whether [item] is on the net of [zone]. A zone without a net joins nothing; a teardrop is part of what it is at. */
    fun isJoined(zone: ZoneItem, item: PlacedItem): Boolean = item.net == zone.net && (zone.isTeardrop || zone.net != 0)

    /** Adds the copper of [item] with [gap] about it. */
    fun addCopper(item: PlacedItem, layer: Layer, gap: Int, holes: PolygonSet) {
        if (item !is PadItem || !item.item.isHullInZones) return item.addTo(holes, layer, gap, error, ErrorSide.OUTSIDE)
        val copper = PolygonSet().also { item.addTo(it, layer, gap, error, ErrorSide.OUTSIDE) }
        holes.addOutline(Polyline(copper.convexHull(), closed = true))
    }

    private fun addHole(item: PlacedItem, gap: Int, holes: PolygonSet) {
        if (item is ViaItem) return holes.addCircle(item.item.at, item.item.drill / 2 + gap, error, ErrorSide.OUTSIDE)
        val hole = item.hole ?: return
        hole.copy(width = hole.width + 2 * gap).addTo(holes, error, ErrorSide.OUTSIDE)
    }

    fun addHole(pad: PadItem, holes: PolygonSet) = addHole(pad, 0, holes)

    private fun addWidestHole(item: PlacedItem, gap: Int, holes: PolygonSet) {
        val width = item.stack.widestHole
        if (width > 0) holes.addCircle(item.place, width / 2 + gap, error, ErrorSide.OUTSIDE)
    }

    /** What a pad that [zone] does not join takes from it where the thermal reliefs are cut. */
    fun addLoosePad(zone: ZoneItem, pad: PadItem, layer: Layer, holes: PolygonSet) {
        val own = zone.item.style.clearance
        val gap = max(physicalGap(pad, zone, layer), own)
        if (rings.hasRing(pad, layer)) return addCopper(pad, layer, gap, holes)
        if (pad.hole == null) return
        addHole(pad, max(physicalHoleGap(pad, zone, layer), gap), holes)
    }

    private fun physicalGap(pad: PadItem, zone: ZoneItem, layer: Layer): Int =
        if (frame.isUserRuled(ConstraintKind.PHYSICAL_CLEARANCE)) gap(ConstraintKind.PHYSICAL_CLEARANCE, pad, zone, layer) else NONE

    private fun physicalHoleGap(pad: PadItem, zone: ZoneItem, layer: Layer): Int = if (frame.isUserRuled(
            ConstraintKind.PHYSICAL_HOLE_CLEARANCE,
        )
    ) {
        gap(ConstraintKind.PHYSICAL_HOLE_CLEARANCE, pad, zone, layer)
    } else {
        NONE
    }

    fun addClearedHole(zone: ZoneItem, via: ViaItem, holes: PolygonSet) = addWidestHole(via, zone.item.style.clearance, holes)

    /** Everything but zones that [zone] has to keep off on [layer], with the space about it. Teardrops are as [filled]. */
    fun clearances(zone: ZoneItem, layer: Layer, loosePads: List<PadItem>, filled: Fills): PolygonSet {
        val shapes = ArrayList<(PolygonSet) -> Unit>()
        val box = zone.box.inflated(frame.widest + MARGIN)
        for (pad in loosePads) addPad(zone, pad, layer, shapes)
        addItems(zone, layer, box, shapes)
        if (frame.isUserRuled(ConstraintKind.PHYSICAL_CLEARANCE)) {
            frame.footprints.filter { it.box.intersects(box) }.forEach { addCourtyard(zone, it, layer, shapes) }
        }
        frame.zonesOn(layer).filter { it.isTeardrop && frame.hasToAvoid(zone, it) }.forEach { addTeardrop(zone, it, layer, filled, shapes) }
        val holes = PolygonSet()
        val parts = shapes.chunked(SHAPES_AT_ONCE)
        for (part in mapInParallel(parts.size) { i -> PolygonSet().also { for (add in parts[i]) add(it) } }) holes.add(part)
        if (!zone.isTeardrop) addKeepouts(zone, layer, holes)
        holes.simplify()
        return holes
    }

    /** Adds the tracks, vias and drawings in [box]. */
    private fun addItems(zone: ZoneItem, layer: Layer, box: Box, shapes: Shapes) {
        val drawn = LinkedHashSet<DrawnItem>()
        val tracks = ArrayList<PlacedItem>()
        frame.facts.view.forEach(layer, box) { item ->
            if (item is DrawnItem) {
                drawn += item
            } else if (item is TrackItem || item is ViaItem) {
                tracks += item
            }
        }
        // Where shapes nearly touch, their union depends on the order in the last few nanometres.
        for (item in tracks.sortedBy { it.key }) addTrack(zone, item, layer, shapes)
        for (edge in EDGES) frame.facts.view.forEach(edge, box) { if (it is DrawnItem) drawn += it }
        addDrawings(zone, drawn, layer, shapes)
    }

    private fun addDrawings(zone: ZoneItem, drawn: Set<DrawnItem>, layer: Layer, shapes: Shapes) {
        val ties = HashMap<ItemKey, List<PadItem>>()
        for (item in drawn.sortedBy { it.key }) {
            val footprint = item.parent
            val mayTie = footprint != null && footprint.item.isNetTie && item.key.part == ItemKey.Part.DRAWING && layer in item.layers
            val isTied = mayTie && ties.getOrPut(footprint.key) { tiedPads(zone, footprint, layer) }.any { it.touches(item, layer) }
            if (!isTied) addDrawing(zone, item, layer, shapes)
        }
    }

    private fun addPad(zone: ZoneItem, pad: PadItem, layer: Layer, shapes: Shapes) {
        val physical = physicalGap(zone, pad, layer)
        val hasRing = rings.hasRing(pad, layer)
        val isPlatedHole = pad.hole != null && pad.item.kind == Pad.Kind.PLATED_HOLE
        val gap = if (hasRing || isPlatedHole) max(physical, gap(ConstraintKind.CLEARANCE, zone, pad, layer)) else physical
        if (hasRing && gap >= 0) shapes += { addCopper(pad, layer, gap + MARGIN, it) }
        var widest = gap
        if (pad.hole != null) {
            val ofHole = max(physicalHoleGap(zone, pad, layer), gap(ConstraintKind.HOLE_CLEARANCE, zone, pad, layer))
            val holeGap = max(if (pad.item.kind == Pad.Kind.HOLE) physical else gap, ofHole)
            if (holeGap >= 0) shapes += { addHole(pad, holeGap + MARGIN, it) }
            widest = holeGap
        }
        if (rings.isCleared(pad, layer)) shapes.addWidestHole(pad, widest)
    }

    private fun Shapes.addWidestHole(item: PlacedItem, gap: Int) {
        add { addWidestHole(item, max(gap, 0) + MARGIN, it) }
    }

    private fun addTrack(zone: ZoneItem, item: PlacedItem, layer: Layer, shapes: Shapes) {
        val isVia = item is ViaItem
        val isJoined = isJoined(zone, item) && !(isVia && rings.isPassed(item, layer))
        val physical = physicalGap(zone, item, layer)
        val gap = if (isJoined) physical else max(physical, gap(ConstraintKind.CLEARANCE, zone, item, layer))
        val hasShape = if (isVia) gap > 0 && rings.hasRing(item, layer) else gap >= 0
        if (hasShape) shapes += { item.addTo(it, layer, gap + MARGIN, error, ErrorSide.OUTSIDE) }
        if (!isVia) return
        var ofHole = physicalHoleGap(zone, item, layer)
        if (!isJoined) ofHole = max(ofHole, gap(ConstraintKind.HOLE_CLEARANCE, zone, item, layer))
        val holeGap = max(gap, ofHole)
        if (holeGap >= 0) shapes += { addHole(item, holeGap + MARGIN, it) }
        if (rings.isCleared(item, layer)) shapes.addWidestHole(item, holeGap)
    }

    /** The pads of a net tie that its shapes may join to [zone]: those on its net and those tied to them. */
    private fun tiedPads(zone: ZoneItem, footprint: FootprintItem, layer: Layer): List<PadItem> {
        val groups = footprint.item.tieGroups()
        val pads = footprint.parts.filterIsInstance<PadItem>()
        val own = pads.filter { isJoined(zone, it) }
        val joined = own.mapNotNullTo(HashSet()) { groups[it.item.number] }
        return pads.filter { layer in it.layers && (it in own || groups[it.item.number] in joined) }
    }

    private fun PadItem.touches(item: DrawnItem, layer: Layer) = box.intersects(item.box) && shape(layer).collides(item.form.shape, 0)

    private fun addDrawing(zone: ZoneItem, item: DrawnItem, layer: Layer, shapes: Shapes) {
        val isEdge = Layer.EDGE_CUTS in item.layers
        val isJoined = item.canBeJoined && isJoined(zone, item)
        val asked = when {
            layer in item.layers && !isJoined -> gap(ConstraintKind.CLEARANCE, zone, item, layer)
            isEdge || Layer.MARGIN in item.layers -> gap(ConstraintKind.EDGE_CLEARANCE, zone, item, layer)
            else -> NONE
        }
        val gap = max(physicalGap(zone, item, layer), asked)
        if (gap >= 0) shapes += { addDrawing(item, layer, gap + MARGIN, isEdge && (layer !in item.layers || isJoined), it) }
    }

    private val DrawnItem.canBeJoined: Boolean get() = form is GraphicForm

    /** Adds a drawing with [gap] about it, or about the middles of its lines with [isThin]. */
    fun addDrawing(item: DrawnItem, layer: Layer, gap: Int, isThin: Boolean, holes: PolygonSet) {
        val form = item.form
        when {
            item.item is BoardPicture || item.item is ReferencePoint || !item.isVisible -> Unit
            form is TextForm && form.isKnockout -> holes.add(form.glyphArea(error, ErrorSide.INSIDE))
            form is TextForm -> holes.add(form.hull(gap, error, ErrorSide.OUTSIDE))
            form is BarcodeForm -> holes.add(form.hull(gap))
            form is GraphicForm && isThin ->
                form.graphic.copy(stroke = form.graphic.stroke.copy(width = 0)).addTo(holes, gap, error, ErrorSide.OUTSIDE)
            else -> item.addTo(holes, layer, gap, error, ErrorSide.OUTSIDE)
        }
    }

    private fun addCourtyard(zone: ZoneItem, footprint: FootprintItem, layer: Layer, shapes: Shapes) {
        val gap = physicalGap(zone, footprint, layer)
        if (gap < 0) return
        val side = if (layer.isOuterCopper) layer else footprint.item.layer
        val courtyard = (if (side.isBack) footprint.form.backCourtyard else footprint.form.frontCourtyard).area
        shapes += { it.add(if (gap == 0) courtyard else courtyard.grown(gap, error)) }
    }

    private fun addTeardrop(zone: ZoneItem, other: ZoneItem, layer: Layer, filled: Fills, shapes: Shapes) {
        val gap = zoneGap(zone, other, layer)
        if (gap >= 0) filled(other to layer)?.let { fill -> shapes += { it.add(fill.grown(gap + MARGIN + error, error)) } }
    }

    /** How far the fill of [zone] stays from that of [other]. */
    fun zoneGap(zone: ZoneItem, other: ZoneItem, layer: Layer): Int =
        max(physicalGap(zone, other, layer), gap(ConstraintKind.CLEARANCE, zone, other, layer))

    /** Adds the areas in which no zone may have copper. */
    fun addKeepouts(zone: ZoneItem, layer: Layer, holes: PolygonSet) {
        for (area in frame.zonesOn(layer)) {
            if (area.item.rule?.forbidsFills != true || !area.hasArea || !area.box.intersects(zone.box.inflated(1))) continue
            holes.add(frame.outlineOf(area).copy().also { it.fracture() })
        }
    }

    private companion object {
        const val NONE = -1

        /** How many shapes a thread makes before it looks for more work. */
        const val SHAPES_AT_ONCE = 64
        val EDGES = listOf(Layer.EDGE_CUTS, Layer.MARGIN)
    }
}

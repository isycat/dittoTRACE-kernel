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
import kotlin.math.max

/** This with everything that is less than [amount] away. */
internal fun PolygonSet.grown(amount: Int, error: Int): PolygonSet = copy().also { it.inflate(amount, CornerStyle.ROUNDED, error) }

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
        val holes = PolygonSet()
        val box = zone.box.inflated(frame.widest + MARGIN)
        for (pad in loosePads) addPad(zone, pad, layer, holes)
        addItems(zone, layer, box, holes)
        if (frame.isUserRuled(ConstraintKind.PHYSICAL_CLEARANCE)) {
            frame.footprints.filter { it.box.intersects(box) }.forEach { addCourtyard(zone, it, layer, holes) }
        }
        frame.zonesOn(layer).filter { it.isTeardrop && frame.hasToAvoid(zone, it) }.forEach { addTeardrop(zone, it, layer, filled, holes) }
        if (!zone.isTeardrop) addKeepouts(zone, layer, holes)
        holes.simplify()
        return holes
    }

    /** Adds the tracks, vias and drawings in [box]. */
    private fun addItems(zone: ZoneItem, layer: Layer, box: Box, holes: PolygonSet) {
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
        for (item in tracks.sortedBy { it.key }) addTrack(zone, item, layer, holes)
        for (edge in EDGES) frame.facts.view.forEach(edge, box) { if (it is DrawnItem) drawn += it }
        addDrawings(zone, drawn, layer, holes)
    }

    private fun addDrawings(zone: ZoneItem, drawn: Set<DrawnItem>, layer: Layer, holes: PolygonSet) {
        val ties = HashMap<ItemKey, List<PadItem>>()
        for (item in drawn.sortedBy { it.key }) {
            val footprint = item.parent
            val mayTie = footprint != null && footprint.item.isNetTie && item.key.part == ItemKey.Part.DRAWING && layer in item.layers
            val isTied = mayTie && ties.getOrPut(footprint.key) { tiedPads(zone, footprint, layer) }.any { it.touches(item, layer) }
            if (!isTied) addDrawing(zone, item, layer, holes)
        }
    }

    private fun addPad(zone: ZoneItem, pad: PadItem, layer: Layer, holes: PolygonSet) {
        val physical = physicalGap(zone, pad, layer)
        val hasRing = rings.hasRing(pad, layer)
        val isPlatedHole = pad.hole != null && pad.item.kind == Pad.Kind.PLATED_HOLE
        var gap = physical
        if (hasRing || isPlatedHole) gap = max(gap, gap(ConstraintKind.CLEARANCE, zone, pad, layer))
        if (hasRing && gap >= 0) addCopper(pad, layer, gap + MARGIN, holes)
        if (pad.hole != null) {
            val ofHole = max(physicalHoleGap(zone, pad, layer), gap(ConstraintKind.HOLE_CLEARANCE, zone, pad, layer))
            gap = max(if (pad.item.kind == Pad.Kind.HOLE) physical else gap, ofHole)
            if (gap >= 0) addHole(pad, gap + MARGIN, holes)
        }
        if (rings.isCleared(pad, layer)) addWidestHole(pad, max(gap, 0) + MARGIN, holes)
    }

    private fun addTrack(zone: ZoneItem, item: PlacedItem, layer: Layer, holes: PolygonSet) {
        val isVia = item is ViaItem
        val isJoined = isJoined(zone, item) && !(isVia && rings.isPassed(item, layer))
        var gap = physicalGap(zone, item, layer)
        if (!isJoined) gap = max(gap, gap(ConstraintKind.CLEARANCE, zone, item, layer))
        if (!isVia) {
            if (gap >= 0) item.addTo(holes, layer, gap + MARGIN, error, ErrorSide.OUTSIDE)
            return
        }
        if (gap > 0 && rings.hasRing(item, layer)) item.addTo(holes, layer, gap + MARGIN, error, ErrorSide.OUTSIDE)
        var ofHole = physicalHoleGap(zone, item, layer)
        if (!isJoined) ofHole = max(ofHole, gap(ConstraintKind.HOLE_CLEARANCE, zone, item, layer))
        gap = max(gap, ofHole)
        if (gap >= 0) addHole(item, gap + MARGIN, holes)
        if (rings.isCleared(item, layer)) addWidestHole(item, max(gap, 0) + MARGIN, holes)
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

    private fun addDrawing(zone: ZoneItem, item: DrawnItem, layer: Layer, holes: PolygonSet) {
        val isEdge = Layer.EDGE_CUTS in item.layers
        val isJoined = item.canBeJoined && isJoined(zone, item)
        val asked = when {
            layer in item.layers && !isJoined -> gap(ConstraintKind.CLEARANCE, zone, item, layer)
            isEdge || Layer.MARGIN in item.layers -> gap(ConstraintKind.EDGE_CLEARANCE, zone, item, layer)
            else -> NONE
        }
        val gap = max(physicalGap(zone, item, layer), asked)
        if (gap >= 0) addDrawing(item, layer, gap + MARGIN, isEdge && (layer !in item.layers || isJoined), holes)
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

    private fun addCourtyard(zone: ZoneItem, footprint: FootprintItem, layer: Layer, holes: PolygonSet) {
        val gap = physicalGap(zone, footprint, layer)
        if (gap < 0) return
        val side = if (layer.isOuterCopper) layer else footprint.item.layer
        val courtyard = (if (side.isBack) footprint.form.backCourtyard else footprint.form.frontCourtyard).area
        holes.add(if (gap == 0) courtyard else courtyard.grown(gap, error))
    }

    private fun addTeardrop(zone: ZoneItem, other: ZoneItem, layer: Layer, filled: Fills, holes: PolygonSet) {
        val gap = zoneGap(zone, other, layer)
        if (gap >= 0) filled(other to layer)?.let { holes.add(it.grown(gap + MARGIN + error, error)) }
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
        val EDGES = listOf(Layer.EDGE_CUTS, Layer.MARGIN)
    }
}

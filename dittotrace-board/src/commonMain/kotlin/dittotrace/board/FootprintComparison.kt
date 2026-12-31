package dittotrace.board

import dittotrace.board.FootprintDifference.What
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.normalized
import dittotrace.geometry.simplify
import dittotrace.geometry.toList
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.compareNatural
import kotlin.math.abs

/** One thing in which a footprint is not as another, with the [item] that it is about, and the [layer] where it is only on one. */
data class FootprintDifference(val what: What, val item: BoardItem? = null, val layer: Layer = Layer.UNDEFINED) {
    enum class What(val text: String) {
        MOUNTING("Footprint types differ"),
        MASK_BRIDGES("'Allow bridged solder mask apertures between pads' settings differ"),
        BOARD_ONLY("'Not in schematic' settings differ"),
        NOT_IN_POSITION_FILES("'Exclude from position files' settings differ"),
        NOT_IN_BOM("'Exclude from bill of materials' settings differ"),
        NOT_IN_SIMULATION("'Exclude from simulation' settings differ"),
        NOT_FITTED("'Do not populate' settings differ"),
        STACKUP("Footprint stackup differs"),
        CLEARANCE("Pad clearance overridden"),
        MASK_MARGIN("Solder mask expansion overridden"),
        PASTE_MARGIN("Solder paste absolute clearance overridden"),
        PASTE_RATIO("Solder paste relative clearance overridden"),
        ZONE_JOIN("Zone connection overridden"),
        NET_TIES("Net tie pad groups differ"),
        DRAWING_COUNT("Graphic item count differs"),
        DRAWING("Drawing differs"),
        BARCODE_COUNT("Barcode count differs"),
        BARCODE("Barcode differs"),
        PAD_COUNT("Pad count differs"),
        PAD_LENGTH_IN_PART("Pad to die length differs"),
        PAD_PLACE("Pad position differs"),
        PAD_NUMBER("Pad has different numbers"),
        PAD_LAYERS("Pad layers differ"),
        PAD_KIND("Pad type differs"),
        PAD_ROLE("Pad fabrication property differs"),
        PAD_ANGLE("Pad orientation differs"),
        PAD_SHAPE("Pad shape type differs"),
        PAD_SIZE("Pad size differs"),
        PAD_SLANT("Pad trapezoid delta differs"),
        PAD_ROUNDING("Pad rounded corners differ"),
        PAD_CHAMFER("Pad chamfered corners differ"),
        PAD_OFFSET("Pad shape offset from hole differs"),
        PAD_DRILL_SHAPE("Pad drill shape differs"),
        PAD_DRILL_SIZE("Pad drill size differs"),
        PAD_OVERRIDES("Pad has overrides"),
        PAD_PRIMITIVES("Pad shape primitives differ"),
        ZONE_COUNT("Rule area count differs"),
        ZONES("Rule areas differ"),
    }
}

/**
 * In what this footprint of a board is not as [library] has it. [layers] are those that the board has. Where the footprint may
 * well differ on a board, such as in its clearances, that only counts [withOverrides].
 */
fun Footprint.differences(library: Footprint, layers: LayerSet, withOverrides: Boolean): List<FootprintDifference> {
    val turned = if (isOnBack == library.isOnBack) library else library.flipped(library.at, TurnOver(Flip.TOP_BOTTOM, layers.copper.size))
    return FootprintComparison(this, turned, layers, withOverrides).run()
}

private class FootprintComparison(
    private val own: Footprint,
    private val other: Footprint,
    private val layers: LayerSet,
    private val withOverrides: Boolean,
) {
    private val found = ArrayList<FootprintDifference>()

    private fun report(isDifferent: Boolean, what: What, item: BoardItem? = null, layer: Layer = Layer.UNDEFINED) {
        if (isDifferent) found += FootprintDifference(what, item, layer)
    }

    private fun <T> compare(a: T, b: T, what: What, item: BoardItem? = null, layer: Layer = Layer.UNDEFINED) =
        report(a != b, what, item, layer)

    fun run(): List<FootprintDifference> {
        compare(own.mounting, other.mounting, What.MOUNTING)
        compareAttribute(Footprint.Attribute.ALLOWS_MASK_BRIDGES, What.MASK_BRIDGES)
        if (withOverrides) compareOverrides()
        compare(own.stackup, other.stackup, What.STACKUP)
        compare(own.netTies, other.netTies, What.NET_TIES)
        compareShapes()
        compareBarcodes()
        comparePads()
        compareZones()
        return found
    }

    private fun compareAttribute(attribute: Footprint.Attribute, what: What) = compare(attribute in own, attribute in other, what)

    private fun compareOverrides() {
        compareAttribute(Footprint.Attribute.BOARD_ONLY, What.BOARD_ONLY)
        compareAttribute(Footprint.Attribute.NOT_IN_POSITION_FILES, What.NOT_IN_POSITION_FILES)
        compareAttribute(Footprint.Attribute.NOT_IN_BOM, What.NOT_IN_BOM)
        compareAttribute(Footprint.Attribute.NOT_IN_SIMULATION, What.NOT_IN_SIMULATION)
        compareAttribute(Footprint.Attribute.NOT_FITTED, What.NOT_FITTED)
        fun <T> compareOwn(what: What, valueOf: (FootprintOverrides) -> T) {
            val value = valueOf(own.overrides)
            report(value != null && value != valueOf(other.overrides), what)
        }
        compareOwn(What.CLEARANCE) { it.clearance }
        compareOwn(What.MASK_MARGIN) { it.maskMargin }
        compareOwn(What.PASTE_MARGIN) { it.pasteMargin }
        compareOwn(What.PASTE_RATIO) { it.pasteMarginRatio }
        compareOwn(What.ZONE_JOIN) { it.zoneJoin }
    }

    private fun compareShapes() {
        val mine = own.drawings.filterIsInstance<BoardShape>()
        val others = other.drawings.filterIsInstance<BoardShape>().map { it to it.figure.foldedRectangle() }.toMutableList()
        report(mine.size != others.size, What.DRAWING_COUNT)
        if (mine.size != others.size) return
        for (shape in mine) {
            val figure = shape.figure.foldedRectangle()
            // Most footprints keep the order of the library, which then takes no search.
            val match = others.indexOfFirst { (candidate, itsFigure) -> isSame(shape, figure, candidate, itsFigure) }
            if (match < 0) report(true, What.DRAWING, shape) else others.removeAt(match)
        }
    }

    private fun isSame(a: BoardShape, figure: Figure, b: BoardShape, other: Figure): Boolean = a.layer == b.layer &&
        a.graphic.fill.kind == b.graphic.fill.kind && (!a.layer.isCopper || a.graphic.stroke == b.graphic.stroke) &&
        isSame(figure, other, true)

    private fun compareBarcodes() {
        val order = compareBy<Barcode> { it.layer.id }.thenBy { it.at }.thenBy { it.text }
        val mine = own.drawings.filterIsInstance<Barcode>().sortedWith(order)
        val others = other.drawings.filterIsInstance<Barcode>().sortedWith(order)
        report(mine.size != others.size, What.BARCODE_COUNT)
        if (mine.size != others.size) return
        for ((a, b) in mine.zip(others)) {
            val isSame = a.text == b.text && isNear(a.at, b.at) && a.size == b.size && a.textHeight == b.textHeight &&
                a.kind == b.kind && a.redundancy == b.redundancy
            report(!isSame, What.BARCODE, a)
        }
    }

    private fun comparePads() {
        val order = Comparator<Pad> { a, b -> compareNatural(a.number, b.number) }.thenBy { it.at }.thenBy { it.stack.main.size }
            .thenBy { it.stack.main.kind }.thenBy { pad -> pad.layers.joinToString { it.fileName } }
        val mine = own.pads.sortedWith(order)
        val others = other.pads.sortedWith(order)
        report(mine.size != others.size, What.PAD_COUNT)
        if (mine.size == others.size) for (i in mine.indices) comparePads(mine[i], others[i])
    }

    private fun comparePads(a: Pad, b: Pad) {
        compare(a.lengthInPart, b.lengthInPart, What.PAD_LENGTH_IN_PART, a)
        report(!isNear(a.at, b.at), What.PAD_PLACE, a)
        compare(a.number, b.number, What.PAD_NUMBER, a)
        val haveSameRings = a.stack.unusedRings == b.stack.unusedRings
        report(!haveSameRings || !areSameLayers(a.layers and layers, b.layers and layers, own.stackup == null), What.PAD_LAYERS, a)
        compare(a.kind, b.kind, What.PAD_KIND, a)
        compare(a.role, b.role, What.PAD_ROLE, a)
        report(areTurned(a, b), What.PAD_ANGLE, a)
        for (layer in shapeLayers(a.stack)) comparePadShapes(a, a.stack.shape(layer), b.stack.shape(layer), layer)
        compare(a.stack.drill?.isSlot, b.stack.drill?.isSlot, What.PAD_DRILL_SHAPE, a)
        compare(a.stack.drill?.size, b.stack.drill?.size, What.PAD_DRILL_SIZE, a)
        if (withOverrides) report(hasOverrides(a, b), What.PAD_OVERRIDES, a)
    }

    private fun comparePadShapes(pad: Pad, a: PadShape, b: PadShape, layer: Layer) {
        compare(a.kind, b.kind, What.PAD_SHAPE, pad, layer)
        compare(a.size, b.size, What.PAD_SIZE, pad, layer)
        compare(a.delta, b.delta, What.PAD_SLANT, pad, layer)
        val isChamfered = a.kind == PadShape.Kind.CHAMFERED_RECTANGLE
        val isRounded = isChamfered || a.kind == PadShape.Kind.ROUNDED_RECTANGLE
        report(isRounded && !isNear(a.cornerRatio, b.cornerRatio), What.PAD_ROUNDING, pad, layer)
        report(isChamfered && (!isNear(a.chamferRatio, b.chamferRatio) || a.chamfered != b.chamfered), What.PAD_CHAMFER, pad, layer)
        report(!isNear(a.offset, b.offset), What.PAD_OFFSET, pad, layer)
        val haveSamePrimitives = a.primitives.size == b.primitives.size && a.primitives.indices.all { i ->
            val (mine, its) = a.primitives[i] to b.primitives[i]
            mine.width == its.width && mine.isFilled == its.isFilled && isSame(mine.figure, its.figure, false)
        }
        report(!haveSamePrimitives, What.PAD_PRIMITIVES, pad, layer)
    }

    private fun hasOverrides(a: Pad, b: Pad): Boolean {
        fun <T> isOwn(a: T, b: T, valueOf: (T) -> Any?): Boolean = valueOf(a).let { it != null && it != valueOf(b) }
        return a.isHullInZones != b.isHullInZones || OWN_VALUES.any { isOwn(a, b, it) } ||
            shapeLayers(a.stack).any { layer -> OWN_VALUES_ON_LAYER.any { isOwn(a.stack.shape(layer), b.stack.shape(layer), it) } }
    }

    /** Whether the pads look turned against each other: round ones never do, and most others not by a half turn. */
    private fun areTurned(a: Pad, b: Pad): Boolean {
        val turn = abs(a.angle.normalized().degrees - b.angle.normalized().degrees).let { if (it > HALF_TURN) FULL_TURN - it else it }
        if (turn <= NEAR_RATIO) return false
        val isSameStack = a.stack.mode == b.stack.mode && a.stack.drill?.isSlot == b.stack.drill?.isSlot
        val shapes = shapeLayers(a.stack).map { a.stack.shape(it) to b.stack.shape(it) }
        val isAlike = shapes.all { (mine, its) ->
            mine.kind == its.kind && listOf(mine.offset, mine.delta, its.offset, its.delta).all { it == Point.ZERO }
        }
        if (!isSameStack || !isAlike) return true
        val isRound = shapes.all { (shape, _) -> shape.isRoundWhole } && a.stack.drill?.isSlot != true
        val isSymmetric = shapes.all { (shape, _) -> shape.kind in SYMMETRIC }
        return !isRound && !(isSymmetric && abs(turn - HALF_TURN) <= NEAR_RATIO)
    }

    private val PadShape.isRoundWhole: Boolean get() = kind == PadShape.Kind.CIRCLE || (kind == PadShape.Kind.OVAL && size.x == size.y)

    private fun shapeLayers(stack: PadStack): Collection<Layer> =
        if (stack.mode == PadStack.Mode.SAME) listOf(Layer.FRONT_COPPER) else stack.shapes.keys.filter { it in layers }

    private fun compareZones() {
        report(own.zones.size != other.zones.size, What.ZONE_COUNT)
        if (own.zones.size != other.zones.size) return
        val fits = own.zones.map { zone -> other.zones.indices.filter { isSame(zone, other.zones[it]) } }
        val taken = IntArray(other.zones.size) { -1 }
        fun place(zone: Int, tried: MutableSet<Int>): Boolean = fits[zone].any { candidate ->
            if (!tried.add(candidate) || (taken[candidate] >= 0 && !place(taken[candidate], tried))) return@any false
            taken[candidate] = zone
            true
        }
        own.zones.forEachIndexed { i, zone -> report(!place(i, HashSet()), What.ZONES, zone) }
    }

    private fun isSame(a: Zone, b: Zone): Boolean {
        val rule = a.rule
        val other = b.rule
        val haveSameRules = if (rule == null || other == null) {
            rule == other
        } else {
            rule.copy(source = other.source, repetition = other.repetition) == other &&
                (!rule.placesFootprints || rule.source == other.source)
        }
        val style = a.style.copy(
            hatch = a.style.hatch.copy(angle = b.style.hatch.angle, hasWideBorder = b.style.hatch.hasWideBorder),
            thieving = b.style.thieving,
            edge = b.style.edge,
            edgePitch = b.style.edgePitch,
        )
        return a.name == b.name && a.priority == b.priority && haveSameRules && style == b.style &&
            isNear(a.style.hatch.angle.degrees, b.style.hatch.angle.degrees) &&
            areSameLayers(a.layers, b.layers and layers, Layer.inner(1) in b.layers) && isSameOutline(a.outline, b.outline)
    }

    private fun isSameOutline(a: Polygon?, b: Polygon?): Boolean {
        if (a == null || b == null) return a == b
        return a.contours.size == b.contours.size && a.contours.indices.all { isSameLine(a.contours[it], b.contours[it]) }
    }

    /** With [mayHaveMoreInner] the first may have inner copper that the second has not. */
    private fun areSameLayers(a: LayerSet, b: LayerSet, mayHaveMoreInner: Boolean): Boolean {
        if (!mayHaveMoreInner) return a == b
        val innerOnlyInFirst = LayerSet.of((a - b).filter { it.isInnerCopper })
        return a - innerOnlyInFirst == b
    }

    private companion object {
        /** How far apart places may be that count as the same. Arcs may be off by more in the middle. */
        const val NEAR = 10
        const val NEAR_MID = 500
        const val NEAR_RATIO = 0.00001
        const val HALF_TURN = 180.0
        const val FULL_TURN = 360.0
        val SYMMETRIC =
            setOf(PadShape.Kind.CIRCLE, PadShape.Kind.RECTANGLE, PadShape.Kind.OVAL, PadShape.Kind.ROUNDED_RECTANGLE)

        /** What a pad and its shape on a layer can say of their own instead of what the footprint or a rule does. */
        val OWN_VALUES: List<(Pad) -> Any?> = listOf(Pad::clearance, Pad::maskMargin, Pad::pasteMargin, Pad::pasteMarginRatio)
        val OWN_VALUES_ON_LAYER: List<(PadShape) -> Any?> =
            listOf(PadShape::zoneJoin, PadShape::thermalGap, PadShape::spokeWidth, PadShape::spokeAngle)

        private const val RECTANGLE_SIDES = 4

        fun isNear(a: Point, b: Point): Boolean = abs(a.x - b.x) <= NEAR && abs(a.y - b.y) <= NEAR

        fun isNear(a: Double, b: Double): Boolean = abs(a - b) <= NEAR_RATIO

        /** Whether two figures are the same, for segments [eitherWay] round. */
        fun isSame(a: Figure, b: Figure, eitherWay: Boolean): Boolean {
            val isTurnedRound = eitherWay && a is Figure.Segment && b is Figure.Segment && isNear(a.start, b.end) && isNear(a.end, b.start)
            return isTurnedRound || isSame(a, b)
        }

        private fun isSame(a: Figure, b: Figure): Boolean {
            val points = pointsOf(a)
            val others = pointsOf(b)
            if (a::class != b::class || !points.indices.all { isNear(points[it], others[it]) }) return false
            return when (a) {
                is Figure.Segment, is Figure.Bezier -> true
                is Figure.Rectangle -> b is Figure.Rectangle && a.cornerRadius == b.cornerRadius
                is Figure.Circle -> b is Figure.Circle && abs(a.radius - b.radius) <= NEAR
                is Figure.Arc -> b is Figure.Arc && (a.mid - b.mid).length <= NEAR_MID
                is Figure.Ellipse -> b is Figure.Ellipse && a.copy(center = b.center) == b
                is Figure.Polygon -> b is Figure.Polygon && isSameLine(a.line, b.line)
            }
        }

        /** The points that a figure is given by, but for a polygon. */
        private fun pointsOf(figure: Figure): List<Point> = when (figure) {
            is Figure.Segment -> listOf(figure.start, figure.end)
            is Figure.Rectangle -> listOf(figure.box.origin, figure.box.end)
            is Figure.Circle -> listOf(figure.center)
            is Figure.Arc -> listOf(figure.start, figure.end)
            is Figure.Bezier -> listOf(figure.start, figure.startControl, figure.endControl, figure.end)
            is Figure.Ellipse -> listOf(figure.center)
            is Figure.Polygon -> emptyList()
        }

        /** A polygon that is a rectangle along the axes, as such. */
        fun Figure.foldedRectangle(): Figure {
            if (this !is Figure.Polygon || line.size != RECTANGLE_SIDES || line.segmentCount != RECTANGLE_SIDES) return this
            val sides = (0 until 4).map(line::segment)
            fun isLevel(side: Segment) = abs(side.a.y - side.b.y) <= NEAR
            fun isUpright(side: Segment) = abs(side.a.x - side.b.x) <= NEAR
            val startsLevel = isLevel(sides[0]) && isUpright(sides[1]) && isLevel(sides[2]) && isUpright(sides[3])
            val startsUpright = isUpright(sides[0]) && isLevel(sides[1]) && isUpright(sides[2]) && isLevel(sides[3])
            return if (startsLevel || startsUpright) Figure.Rectangle(line.box.origin, line.box.end) else this
        }

        /** Whether two closed lines go through the same corners, wherever they start and whichever way they go. */
        fun isSameLine(first: Polyline, second: Polyline): Boolean {
            val a = first.copy().apply { simplify() }.points.toList()
            val b = second.copy().apply { simplify() }.points.toList()
            if (a.size != b.size) return false
            return a.isEmpty() || b.indices.any { shift ->
                a.indices.all { isNear(a[it], b[(shift + it) % b.size]) } ||
                    a.indices.all { isNear(a[it], b[(shift - it + b.size) % b.size]) }
            }
        }
    }
}

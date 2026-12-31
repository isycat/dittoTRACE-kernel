package dittotrace.board.checks

import dittotrace.board.CURVE_ERROR
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.rules.BoardCheck
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.drawing.box
import dittotrace.drawing.covers
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.collides
import dittotrace.geometry.covers
import dittotrace.geometry.toList
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import kotlin.math.abs

/** Pads that cannot be made as they are drawn, or that are not what their kind of pad is for. */
internal object PadCheck : ItemCheck() {
    override val finds = listOf(BoardCheck.PADSTACK, BoardCheck.PADSTACK_INVALID, BoardCheck.PAD_WITHOUT_HOLE)

    /** A hole that is not wider than this is none. */
    private const val LEAST_HOLE = 4

    /** The most of the shorter side of a pad that a corner can take. */
    private const val HALF = 0.5

    /** How far off its curve a corner of an outline can be. */
    private const val ROUNDING = 2

    private val FIDUCIALS = setOf(Pad.Role.GLOBAL_FIDUCIAL, Pad.Role.LOCAL_FIDUCIAL)
    private val FRONT = LayerSet.of(Layer.FRONT_COPPER)
    private val BACK = LayerSet.of(Layer.BACK_COPPER)
    private val MASKS_AND_PASTES = LayerSet.of(listOf(Layer.FRONT_MASK, Layer.BACK_MASK, Layer.FRONT_PASTE, Layer.BACK_PASTE))

    override fun check(item: PlacedItem, desk: Desk) {
        if (item !is PadItem) return
        val say = Say(item, desk)
        for (layer in item.item.stack.shapes.keys) checkShape(item, layer, say)
        checkRole(item.item, say)
        when (item.item.kind) {
            Pad.Kind.PLATED_HOLE, Pad.Kind.HOLE -> {
                val hole = item.item.hole
                if (hole.x <= 0 || (hole.y <= 0 && item.item.stack.drill?.isSlot == true)) say(BoardCheck.PAD_WITHOUT_HOLE, "")
            }
            Pad.Kind.EDGE_CONNECTOR, Pad.Kind.SURFACE -> checkSurface(item.item, say)
            Pad.Kind.NOT_PART -> checkNotPart(item, say)
        }
    }

    private class Say(private val pad: PadItem, private val desk: Desk) {
        operator fun invoke(check: BoardCheck, detail: String) =
            desk.report(check, listOf(pad), Place(pad.place), pad.item.mainLayer, detail)

        fun questionable(detail: String) = invoke(BoardCheck.PADSTACK, detail)

        fun invalid(detail: String) = invoke(BoardCheck.PADSTACK_INVALID, detail)
    }

    private val Pad.hole: Point get() = stack.drill?.size ?: Point.ZERO

    private val Pad.mainLayer: Layer get() = when {
        kind == Pad.Kind.PLATED_HOLE || kind == Pad.Kind.HOLE -> layers.firstOrNull() ?: Layer.UNDEFINED
        else -> layers.copper.firstOrNull() ?: layers.firstOrNull() ?: Layer.UNDEFINED
    }

    private val Pad.kindName: String get() = when (kind) {
        Pad.Kind.PLATED_HOLE -> "Through-hole"
        Pad.Kind.SURFACE -> "SMD"
        Pad.Kind.HOLE -> "NPTH"
        Pad.Kind.EDGE_CONNECTOR -> "Connector"
        Pad.Kind.NOT_PART -> "Non-component"
    }

    private fun checkShape(item: PadItem, layer: Layer, say: Say) {
        val pad = item.item
        val shape = pad.stack.shape(layer)
        val isCustom = shape.kind == PadShape.Kind.CUSTOM
        val size = if (isCustom) Point(item.box.width.toInt(), item.box.height.toInt()) else shape.size
        val isFlat = size.x <= 0 || (size.y <= 0 && shape.kind != PadShape.Kind.CIRCLE)
        if (!isCustom && isFlat) say.invalid("Pad must have a positive size")
        if (!pad.layers.copper.isEmpty() && pad.hole.x > 0) checkHole(item, layer, say)
        if ((pad.clearance ?: 0) < 0) say.questionable("negative local clearance values have no effect")
        checkMargins(item, shape, size, say)
        checkCorners(shape, say)
        if (isCustom && item.placed.area(layer, 0, CURVE_ERROR, ErrorSide.INSIDE).outlineCount > 1) {
            say.invalid("custom pad shape must resolve to a single polygon")
        }
    }

    private fun checkHole(item: PadItem, layer: Layer, say: Say) {
        val size = item.item.hole
        if (size.x <= LEAST_HOLE || size.y <= LEAST_HOLE) say.invalid("PTH pad hole size must be larger than ${measure(LEAST_HOLE)}")
        val area = item.placed.area(layer, 0, CURVE_ERROR, ErrorSide.INSIDE)
        if (item.item.kind == Pad.Kind.PLATED_HOLE) {
            val hole = item.placed.hole ?: return
            // A hole has no hollows, so that what has all its corners in it is inside.
            val isAllHole = area.polygons.all { polygon -> polygon.outline.points.toList().all { hole.collides(it, ROUNDING) } }
            if (isAllHole) say.questionable("PTH pad hole leaves no copper")
        } else if (!area.covers(item.placed.at)) {
            say.questionable("pad hole not inside pad shape")
        }
    }

    private fun checkMargins(item: PadItem, shape: PadShape, size: Point, say: Say) {
        val pad = item.item
        val mask = -(pad.maskMargin ?: 0)
        if (mask > 0) {
            if (shape.kind == PadShape.Kind.CUSTOM) {
                val isLarger = shape.primitives.any {
                    Graphic(it.figure, Stroke(it.width)).box.let { box ->
                        mask > box.width ||
                            mask > box.height
                    }
                }
                if (isLarger) {
                    say.questionable("negative solder mask clearance is larger than some shape primitives; results may be surprising")
                }
            } else if (mask > size.x || mask > size.y) {
                say.questionable("negative solder mask clearance is larger than pad; no solder mask will be generated")
            }
        }
        val ratio = pad.pasteMarginRatio ?: 0.0
        fun paste(length: Int) = length + (pad.pasteMargin ?: 0) + (length * ratio).rounded()
        if (paste(size.x) <= 0 || paste(size.y) <= 0) {
            say.questionable("negative solder paste margin is larger than pad; no solder paste mask will be generated")
        }
    }

    private fun checkCorners(shape: PadShape, say: Say) {
        when (shape.kind) {
            PadShape.Kind.ROUNDED_RECTANGLE -> when {
                shape.cornerRatio < 0 -> say.invalid("negative corner radius is not allowed")
                shape.cornerRatio > HALF -> say.questionable("corner size will make pad circular")
            }
            PadShape.Kind.CHAMFERED_RECTANGLE -> when {
                shape.chamferRatio < 0 -> say.invalid("negative corner chamfer is not allowed")
                shape.chamferRatio > HALF -> say.invalid("corner chamfer is too large")
            }
            PadShape.Kind.TRAPEZOID -> if (abs(shape.delta.x) > shape.size.y || abs(shape.delta.y) > shape.size.x) {
                say.invalid("trapezoid delta is too large")
            }
            else -> Unit
        }
    }

    private fun checkRole(pad: Pad, say: Say) {
        val isPlated = pad.kind == Pad.Kind.PLATED_HOLE
        val isBare = pad.kind == Pad.Kind.HOLE
        val isOnOuterLayer = pad.layers.intersects(FRONT) || pad.layers.intersects(BACK)
        if (!isOnOuterLayer && pad.hole != Point.ZERO && !isBare) {
            say.questionable("plated through holes normally have a copper pad on at least one outer layer")
        }
        val isPressFit = isPlated && pad.hole.x > 0 && pad.hole.x == pad.hole.y
        val fault = when (pad.role) {
            in FIDUCIALS -> "'fiducial' pads are normally plated".takeIf { isBare }
            Pad.Role.TEST_POINT -> "'testpoint' pads are normally plated".takeIf { isBare }
            Pad.Role.HEAT_SINK -> "'heatsink' pads are normally plated".takeIf { isBare }
            Pad.Role.CASTELLATED -> "'castellated' pads are normally PTH".takeIf { !isPlated }
            Pad.Role.BGA -> "'BGA' property is for SMD pads".takeIf { pad.kind != Pad.Kind.SURFACE }
            Pad.Role.MECHANICAL -> "'mechanical' pads are normally PTH".takeIf { !isPlated }
            Pad.Role.PRESS_FIT -> "'press-fit' pads are normally PTH with round holes".takeIf { !isPressFit }
            else -> null
        }
        if (fault != null) say.questionable(fault)
    }

    private fun checkSurface(pad: Pad, say: Say) {
        val hasPaste = Layer.FRONT_PASTE in pad.layers || Layer.BACK_PASTE in pad.layers
        if (pad.kind == Pad.Kind.EDGE_CONNECTOR && hasPaste) {
            say.questionable("connector pads normally have no solder paste; use a SMD pad instead")
        }
        checkNoHole(pad, say)
        val copper = pad.layers.copper
        checkOneLayer(pad, say)
        if (copper.isEmpty()) return
        if (!copper.intersects(FRONT) && !copper.intersects(BACK)) say.questionable("${pad.kindName} pad has no outer layers")
        checkSides(pad, say)
    }

    private fun checkNotPart(item: PadItem, say: Say) {
        val pad = item.item
        checkNoHole(pad, say)
        val copper = pad.layers.copper
        if (copper.isEmpty()) return say.invalid("${pad.kindName} pad has no copper layers")
        checkOneLayer(pad, say)
        if (!copper.intersects(FRONT) && !copper.intersects(BACK) && pad.layers.intersects(MASKS_AND_PASTES)) {
            say.invalid("${pad.kindName} pad on an inner layer cannot have mask or paste layers")
        }
        checkSides(pad, say)
        if (item.footprint?.stackup == null && copper.any { it.isInnerCopper }) {
            say.questionable("${pad.kindName} pad on inner layers requires a custom footprint stackup")
        }
    }

    private fun checkNoHole(pad: Pad, say: Say) {
        if (pad.hole.x > 0 || pad.hole.y > 0) say.invalid("${pad.kindName} pad has a hole")
    }

    private fun checkOneLayer(pad: Pad, say: Say) {
        if (pad.layers.copper.size > 1) say.questionable("${pad.kindName} pad has more than one copper layer")
    }

    private fun checkSides(pad: Pad, say: Say) {
        for ((name, front, back) in listOf(
            Triple("mask", Layer.FRONT_MASK, Layer.BACK_MASK),
            Triple("paste", Layer.FRONT_PASTE, Layer.BACK_PASTE),
        )) {
            val isAcross =
                (Layer.FRONT_COPPER in pad.layers && back in pad.layers) || (Layer.BACK_COPPER in pad.layers && front in pad.layers)
            if (isAcross) say.questionable("${pad.kindName} pad has copper and $name layers on different sides of the board")
        }
    }
}

package dittotrace.board.files

import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.UnusedRings
import dittotrace.board.ZoneJoin
import dittotrace.drawing.Figure
import dittotrace.files.KicadFormat
import dittotrace.files.flag
import dittotrace.files.id
import dittotrace.files.properties
import dittotrace.files.text
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.normalized
import dittotrace.model.Layer
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.list

internal val PAD_KINDS = mapOf(
    Pad.Kind.PLATED_HOLE to "thru_hole",
    Pad.Kind.SURFACE to "smd",
    Pad.Kind.EDGE_CONNECTOR to "connect",
    Pad.Kind.NOT_PART to "non_component",
    Pad.Kind.HOLE to "np_thru_hole",
)

internal val PAD_ROLES = mapOf(
    Pad.Role.BGA to "pad_prop_bga",
    Pad.Role.GLOBAL_FIDUCIAL to "pad_prop_fiducial_glob",
    Pad.Role.LOCAL_FIDUCIAL to "pad_prop_fiducial_loc",
    Pad.Role.TEST_POINT to "pad_prop_testpoint",
    Pad.Role.HEAT_SINK to "pad_prop_heatsink",
    Pad.Role.CASTELLATED to "pad_prop_castellated",
    Pad.Role.MECHANICAL to "pad_prop_mechanical",
    Pad.Role.PRESS_FIT to "pad_prop_pressfit",
)

internal val PAD_SHAPES = mapOf(
    PadShape.Kind.CIRCLE to "circle",
    PadShape.Kind.RECTANGLE to "rect",
    PadShape.Kind.OVAL to "oval",
    PadShape.Kind.TRAPEZOID to "trapezoid",
    PadShape.Kind.CHAMFERED_RECTANGLE to "roundrect",
    PadShape.Kind.ROUNDED_RECTANGLE to "roundrect",
    PadShape.Kind.CUSTOM to "custom",
)

internal fun SyntaxWriter.pad(pad: Pad, frame: WriteFrame): Unit = list("pad") {
    val stack = pad.stack
    val main = stack.main
    string(pad.number)
    word(PAD_KINDS.getValue(pad.kind))
    word(PAD_SHAPES.getValue(main.kind))
    list("at") {
        point(pad.at)
        val angle = frame.onBoard(pad.angle).normalized()
        if (angle != Angle.ZERO) tenDigits(angle.degrees)
    }
    place("size", main.size)
    if (main.delta != Point.ZERO) place("rect_delta", main.delta)
    drill(stack)
    extraDrills(stack)
    pad.role?.let { word("property", PAD_ROLES.getValue(it)) }
    pad.terminal?.let { word("sim_electrical_type", it.name.lowercase()) }
    layers(pad.layers, frame)
    if (pad.kind == Pad.Kind.PLATED_HOLE) unusedRings(pad, frame)
    corners(main)
    if (frame.isOnNet(pad.net)) text("net", frame.netName(pad.net))
    if (pad.pinName.isNotEmpty()) text("pinfunction", pad.pinName)
    if (pad.pinType.isNotEmpty()) text("pintype", pad.pinType)
    distances(pad)
    if (main.kind == PadShape.Kind.CUSTOM) customShape(main, pad.isHullInZones, sayClearance = true)
    teardrops(pad.teardrops)
    if (frame.format >= KicadFormat.KICAD_10) sides("tenting", stack.front.hasMask, stack.back.hasMask) else oldTenting(stack)
    id(pad.id)
    if (stack.mode != PadStack.Mode.SAME) otherShapes(pad, frame)
    properties(pad.properties)
}

/** Says it as KiCad 9 does, which knows only pads that differ from the board on both sides. */
private fun SyntaxWriter.oldTenting(stack: PadStack) {
    if (stack.front.hasMask == null && stack.back.hasMask == null) return
    val covered = listOfNotNull("front".takeIf { stack.front.hasMask == true }, "back".takeIf { stack.back.hasMask == true })
    list("tenting") { covered.ifEmpty { listOf("none") }.forEach { word(it) } }
}

private fun SyntaxWriter.unusedRings(pad: Pad, frame: WriteFrame) {
    val rings = pad.stack.unusedRings
    flag("remove_unused_layers", rings != UnusedRings.KEEP)
    if (rings == UnusedRings.KEEP) return
    flag("keep_end_layers", rings == UnusedRings.KEEP_ENDS)
    if (frame.board != null) zoneLayers(pad.zoneLayers, frame)
}

private fun SyntaxWriter.distances(pad: Pad) {
    val main = pad.stack.main
    if (pad.lengthInPart != 0) lengths("die_length", pad.lengthInPart)
    if (pad.delayInPart != 0) list("die_delay") { units(pad.delayInPart, DELAY_PLACES) }
    pad.maskMargin?.let { lengths("solder_mask_margin", it) }
    pad.pasteMargin?.let { lengths("solder_paste_margin", it) }
    pad.pasteMarginRatio?.let { number("solder_paste_margin_ratio", it) }
    pad.clearance?.let { lengths("clearance", it) }
    main.zoneJoin?.let { zoneJoin(it) }
    main.spokeWidth?.let { lengths("thermal_bridge_width", it) }
    if (main.spokeAngle != main.usualSpokeAngle) angle("thermal_bridge_angle", main.spokeAngle)
    main.thermalGap?.let { lengths("thermal_gap", it) }
}

/** How many decimal places of a picosecond a delay has. */
internal const val DELAY_PLACES = 6

private fun SyntaxWriter.drill(stack: PadStack) {
    val size = stack.drill?.size ?: Point.ZERO
    val offset = stack.main.offset
    val hasOffset = offset != Point.ZERO || stack.shapes.values.any { it.offset != offset }
    if (size.x <= 0 && size.y <= 0 && !hasOffset) return
    list("drill") {
        if (stack.drill?.isSlot == true) word("oval")
        if (size.x > 0) length(size.x)
        if (size.y > 0 && size.x != size.y) length(size.y)
        if (hasOffset) place("offset", offset)
    }
}

internal fun SyntaxWriter.zoneJoin(join: ZoneJoin) = int("zone_connect", join.ordinal)

private fun SyntaxWriter.corners(shape: PadShape) {
    val isChamfered = shape.kind == PadShape.Kind.CHAMFERED_RECTANGLE
    if (isChamfered || shape.kind == PadShape.Kind.ROUNDED_RECTANGLE) number("roundrect_rratio", shape.cornerRatio)
    if (!isChamfered) return
    number("chamfer_ratio", shape.chamferRatio)
    list("chamfer") { for (corner in PadShape.Corner.entries) if (corner in shape.chamfered) word(corner.name.lowercase()) }
}

private fun SyntaxWriter.customShape(shape: PadShape, isHullInZones: Boolean, sayClearance: Boolean) {
    list("options") {
        if (sayClearance) word("clearance", if (isHullInZones) "convexhull" else "outline")
        word("anchor", if (shape.anchor == PadShape.Kind.RECTANGLE) "rect" else "circle")
    }
    list("primitives") {
        for (primitive in shape.primitives) {
            val figure = primitive.figure
            val name = when (figure) {
                is Figure.Segment -> if (primitive.isGuide) "gr_vector" else "gr_line"
                is Figure.Rectangle -> if (primitive.isGuide) "gr_bbox" else "gr_rect"
                is Figure.Arc -> "gr_arc"
                is Figure.Circle -> "gr_circle"
                is Figure.Bezier -> "gr_curve"
                is Figure.Polygon -> "gr_poly"
                is Figure.Ellipse -> continue
            }
            list(name) {
                figure(figure)
                if (!primitive.isGuide) lengths("width", primitive.width)
                if (canBeFilled(figure)) flag("fill", primitive.isFilled)
            }
        }
    }
}

private fun SyntaxWriter.otherShapes(pad: Pad, frame: WriteFrame) = list("padstack") {
    val stack = pad.stack
    fun shape(name: String, layer: Layer) = list("layer") {
        string(name)
        otherShape(stack.shape(layer), pad.isHullInZones, sayClearance = frame.format == KicadFormat.KICAD_11)
    }
    if (stack.mode == PadStack.Mode.FRONT_INNER_BACK) {
        word("mode", "front_inner_back")
        shape("Inner", PadStack.INNER)
        shape("B.Cu", Layer.BACK_COPPER)
    } else {
        word("mode", "custom")
        for (layer in frame.copperStack) {
            if (layer == Layer.FRONT_COPPER || (frame.board == null && layer !in stack.shapes)) continue
            shape(layer.fileName, layer)
        }
    }
}

private fun SyntaxWriter.otherShape(shape: PadShape, isHullInZones: Boolean, sayClearance: Boolean) {
    word("shape", PAD_SHAPES.getValue(shape.kind))
    place("size", shape.size)
    if (shape.delta != Point.ZERO) place("rect_delta", shape.delta)
    if (shape.offset != Point.ZERO) place("offset", shape.offset)
    corners(shape)
    if (shape.kind == PadShape.Kind.CUSTOM) customShape(shape, isHullInZones, sayClearance)
    if (shape.spokeAngle != shape.usualSpokeAngle) angle("thermal_bridge_angle", shape.spokeAngle)
    shape.thermalGap?.let { lengths("thermal_gap", it) }
    shape.spokeWidth?.let { lengths("thermal_bridge_width", it) }
    shape.clearance?.let { lengths("clearance", it) }
    shape.zoneJoin?.let { zoneJoin(it) }
}

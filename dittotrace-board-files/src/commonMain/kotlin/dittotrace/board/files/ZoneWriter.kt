package dittotrace.board.files

import dittotrace.board.RuleArea
import dittotrace.board.Zone
import dittotrace.board.ZoneJoin
import dittotrace.board.ZoneStyle
import dittotrace.files.flag
import dittotrace.files.id
import dittotrace.files.properties
import dittotrace.files.text
import dittotrace.geometry.Point
import dittotrace.geometry.isNotEmpty
import dittotrace.model.Layer
import dittotrace.model.displayOrder
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.list

internal val ZONE_EDGES = mapOf(
    ZoneStyle.Edge.PLAIN to "none",
    ZoneStyle.Edge.HATCHED to "edge",
    ZoneStyle.Edge.FULLY_HATCHED to "full",
)

private val PAD_JOINS = mapOf(ZoneJoin.SPOKES_FOR_HOLES to "thru_hole_only", ZoneJoin.SOLID to "yes", ZoneJoin.NONE to "no")

internal fun SyntaxWriter.zone(zone: Zone, frame: WriteFrame): Unit = list("zone") {
    val rule = zone.rule
    if (zone.isOnCopper && rule == null && frame.isOnNet(zone.net)) text("net", frame.netName(zone.net))
    lockedFlag(zone)
    layersOf(zone, frame)
    if (zone.teardrop == null) {
        id(zone.id)
        if (zone.name.isNotEmpty()) text("name", zone.name)
    }
    style(zone)
    if (rule != null) rule(rule)
    fill(zone)
    for (layer in zone.hatchOffsets.keys.sorted()) hatchOffset(layer, zone.hatchOffsets.getValue(layer))
    for (line in zone.outline?.contours.orEmpty()) if (line.isNotEmpty()) list("polygon") { outline(line) }
    fills(zone)
    properties(zone.properties)
}

private fun SyntaxWriter.style(zone: Zone) {
    val style = zone.style
    list("hatch") {
        word(ZONE_EDGES.getValue(style.edge))
        length(style.edgePitch)
    }
    if (zone.priority > 0) int("priority", zone.priority)
    zone.teardrop?.let { kind ->
        list("attr") { list("teardrop") { word("type", if (kind == Zone.Teardrop.AT_PAD) "padvia" else "track_end") } }
    }
    list("connect_pads") {
        PAD_JOINS[style.padJoin]?.let { word(it) }
        lengths("clearance", style.clearance)
    }
    lengths("min_thickness", style.minWidth)
}

private fun SyntaxWriter.fills(zone: Zone) {
    for (layer in zone.layers) {
        val fill = zone.fills[layer] ?: continue
        fill.polygons.polygons.forEachIndexed { i, polygon ->
            list("filled_polygon") {
                layer(layer)
                if (i in fill.islands) flag("island", true)
                outline(polygon.outline)
            }
        }
    }
}

internal fun SyntaxWriter.hatchOffset(layer: Layer, offset: Point) = list("property") {
    layer(layer)
    list("hatch_position") { place("xy", offset) }
}

private fun SyntaxWriter.rule(rule: RuleArea) {
    fun allowed(name: String, isForbidden: Boolean) = word(name, if (isForbidden) "not_allowed" else "allowed")
    list("keepout") {
        allowed("tracks", rule.forbidsTracks)
        allowed("vias", rule.forbidsVias)
        allowed("pads", rule.forbidsPads)
        allowed("copperpour", rule.forbidsFills)
        allowed("footprints", rule.forbidsFootprints)
    }
    list("placement") {
        flag("enabled", rule.placesFootprints)
        when (val source = rule.source) {
            is RuleArea.PlacementSource.Sheet -> text("sheetname", source.name)
            is RuleArea.PlacementSource.ComponentClass -> text("component_class", source.name)
            is RuleArea.PlacementSource.OfGroup -> text("group", source.name)
        }
        rule.repetition?.let { repetition ->
            list("link") {
                string(repetition.link.toString())
                flag("placement", repetition.options.placement)
                flag("routing", repetition.options.routing)
                flag("connected_routing", repetition.options.onlyConnectedRouting)
                flag("other_items", repetition.options.otherItems)
                flag("group_items", repetition.options.groupsItems)
                flag("locked_items", repetition.options.lockedItems)
                repetition.options.anchor?.let { text("anchor", it.toString()) }
            }
        }
    }
}

private fun SyntaxWriter.fill(zone: Zone) = list("fill") {
    val style = zone.style
    if (zone.isFilled) word("yes")
    when (style.mode) {
        ZoneStyle.Mode.SOLID -> {}
        ZoneStyle.Mode.HATCH -> word("mode", "hatch")
        ZoneStyle.Mode.THIEVING -> word("mode", "thieving")
    }
    if (zone.teardrop == null) {
        lengths("thermal_gap", style.thermalGap)
        lengths("thermal_bridge_width", style.spokeWidth)
    }
    if (style.corners != ZoneStyle.Corners.SHARP) {
        word("smoothing", if (style.corners == ZoneStyle.Corners.CHAMFERED) "chamfer" else "fillet")
        if (style.cornerRadius != 0) lengths("radius", style.cornerRadius)
    }
    int("island_removal_mode", style.islands.ordinal)
    if (style.islands == ZoneStyle.Islands.REMOVE_SMALL) lengths("island_area_min", (style.minIslandArea / UNITS_PER_MILLIMETRE).toInt())
    when (style.mode) {
        ZoneStyle.Mode.SOLID -> {}
        ZoneStyle.Mode.HATCH -> hatch(style.hatch)
        ZoneStyle.Mode.THIEVING -> thieving(style.thieving)
    }
}

internal const val UNITS_PER_MILLIMETRE = 1_000_000L

private fun SyntaxWriter.hatch(hatch: ZoneStyle.Hatch) {
    lengths("hatch_thickness", hatch.width)
    lengths("hatch_gap", hatch.gap)
    number("hatch_orientation", hatch.angle.degrees)
    if (hatch.smoothing > 0) {
        int("hatch_smoothing_level", hatch.smoothing)
        number("hatch_smoothing_value", hatch.smoothingValue)
    }
    word("hatch_border_algorithm", if (hatch.hasWideBorder) "hatch_thickness" else "min_thickness")
    number("hatch_min_hole_area", hatch.minHoleRatio)
}

private fun SyntaxWriter.thieving(thieving: ZoneStyle.Thieving) = list("thieving") {
    word("type", thieving.pattern.name.lowercase())
    lengths("size", thieving.size)
    lengths("gap", thieving.gap)
    lengths("width", thieving.lineWidth)
    flag("stagger", thieving.isStaggered)
    number("orientation", thieving.angle.degrees)
}

private fun SyntaxWriter.layersOf(zone: Zone, frame: WriteFrame) {
    val layers = frame.board?.let { zone.layers and it.layers.enabled } ?: zone.layers
    if (layers.size > 1) layers(layers, frame, zone.isOnCopper) else layer(zone.layers.displayOrder().firstOrNull() ?: Layer.UNDEFINED)
}

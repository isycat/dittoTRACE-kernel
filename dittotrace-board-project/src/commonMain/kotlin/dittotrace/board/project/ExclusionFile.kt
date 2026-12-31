package dittotrace.board.project

import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.Exclusion
import dittotrace.files.Json
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Uuid

private const val EXCLUSIONS = "board.design_settings.drc_exclusions"

/** The faults that a `.kicad_pro` [file] accepts on its board. */
fun exclusions(file: Json.Object): List<Exclusion> = file.list(EXCLUSIONS).mapNotNull(::exclusion)

/** This `.kicad_pro` file with [exclusions] in place of those that it has. */
fun Json.Object.withExclusions(exclusions: List<Exclusion>): Json.Object = with(EXCLUSIONS, Json.Array(exclusions.map(::json)))

private fun exclusion(json: Json): Exclusion? = when (json) {
    is Json.Object -> exclusion(json)
    is Json.Text -> exclusion(json.value, "")
    is Json.Array -> (json.items.firstOrNull() as? Json.Text)?.let {
        exclusion(it.value, (json.items.getOrNull(1) as? Json.Text)?.value.orEmpty())
    }
    else -> null
}

private fun exclusion(json: Json.Object): Exclusion? {
    val marker = json["marker"] as? Json.Object ?: return null
    val check = CHECKS[marker.text("error_type")?.removePrefix(CHECK_PREFIX)] ?: return null

    // Numbers of 64 bits are written as texts.
    fun length(name: String) = marker.text("position.$name")?.toIntOrNull() ?: marker.whole("position.$name") ?: 0
    return Exclusion(
        check,
        Point(length("x_nm"), length("y_nm")),
        marker.list("items").mapNotNull { (it as? Json.Object)?.text("value")?.let(Uuid::parse) },
        marker.text("layer")?.let { Layer.ofFileName(it.removePrefix(LAYER_PREFIX).replace('_', '.')) } ?: Layer.UNDEFINED,
        json.text("comment").orEmpty(),
    )
}

private fun json(exclusion: Exclusion): Json {
    val name = NAMES[exclusion.check] ?: return Json.Array(listOf(Json.Text(text(exclusion)), Json.Text(exclusion.comment)))
    val marker = LinkedHashMap<String, Json>()
    marker["error_type"] = Json.Text(CHECK_PREFIX + name)
    marker["position"] = Json.Object(
        mapOf("x_nm" to Json.Text(exclusion.at.x.toString()), "y_nm" to Json.Text(exclusion.at.y.toString())),
    )
    marker["items"] = Json.Array(exclusion.items.map { Json.Object(mapOf("value" to Json.Text(it.toString()))) })
    if (exclusion.layer != Layer.UNDEFINED) marker["layer"] = Json.Text(LAYER_PREFIX + exclusion.layer.fileName.replace('.', '_'))
    marker["marker_type"] = Json.Text(if (exclusion.check in COMPARING) "MT_PARITY" else "MT_DRC")
    val members = linkedMapOf<String, Json>("marker" to Json.Object(marker))
    if (exclusion.comment.isNotEmpty()) members["comment"] = Json.Text(exclusion.comment)
    return Json.Object(members)
}

/** The older form, for a check that the newer one has no name for. */
private fun text(exclusion: Exclusion): String {
    val items = List(2) { exclusion.items.getOrNull(it) ?: Uuid.NIL }
    return "${exclusion.check.key}|${exclusion.at.x}|${exclusion.at.y}|${items[0]}|${items[1]}"
}

/** This as KiCad 10 writes it, or null where that does not have the check or does not know what this is about. */
fun Exclusion.toKicad10(): Json? {
    if (check in NEW_IN_11) return null
    val key = if (check == BoardCheck.LINE_WIDTH) "text_thickness" else check.key
    val about = aboutForKicad10() ?: return null
    return Json.Array(listOf(Json.Text("$key|${at.x}|${at.y}|$about"), Json.Text(comment)))
}

/** The items and the layer, in the order that KiCad 10 has for the check. */
private fun Exclusion.aboutForKicad10(): String? {
    val (first, second) = List(2) { items.getOrNull(it) ?: Uuid.NIL }
    val layer = layer.takeIf { it != Layer.UNDEFINED }?.fileName
    return when (check) {
        BoardCheck.COPPER_SLIVER, BoardCheck.GENERIC_WARNING, BoardCheck.GENERIC_ERROR ->
            if (items.size < 2) layer?.let { "$first|$it" } else null
        BoardCheck.STARVED_THERMAL -> layer?.let { "$first|$second|$it" }
        BoardCheck.UNCONNECTED -> layer?.let { "$it|$LONG_FORM|$first|$second" } ?: "$first|$second"
        BoardCheck.UNRESOLVED_VARIABLE -> if (items.isEmpty()) null else "$first|$second"
        else -> "$first|$second"
    }
}

/** Reads `check|x|y|item|item`, which newer files have a layer or other items after. */
private fun exclusion(text: String, comment: String): Exclusion? {
    val parts = text.split('|')
    val check = BoardCheck.find(parts[0]) ?: return null
    if (parts.size < SHORT) return null

    fun items(from: Int, count: Int) = parts.drop(from).take(count).mapNotNull(Uuid::parse).filter { it != Uuid.NIL }

    fun layer(at: Int) = parts.getOrNull(at)?.let(Layer::ofFileName)?.takeIf { it != Layer.UNDEFINED } ?: Layer.FRONT_COPPER
    val at = Point(parts[1].toIntOrNull() ?: 0, parts[2].toIntOrNull() ?: 0)
    return when (check) {
        BoardCheck.COPPER_SLIVER, BoardCheck.GENERIC_WARNING, BoardCheck.GENERIC_ERROR ->
            Exclusion(check, at, items(FIRST_ITEM, 1), layer(FIRST_ITEM + 1), comment)
        BoardCheck.UNCONNECTED ->
            // The two items of the longer form come after those that joined copper stood for.
            Exclusion(check, at, items(if (parts.size > SHORT) SHORT else FIRST_ITEM, 2), Layer.FRONT_COPPER, comment)
        BoardCheck.STARVED_THERMAL -> Exclusion(check, at, items(FIRST_ITEM, 2), layer(SHORT), comment)
        else -> Exclusion(check, at, items(FIRST_ITEM, 2), comment = comment)
    }
}

private const val FIRST_ITEM = 3
private const val SHORT = 5

/** What stands where the longer form for ends that are not connected begins. */
private const val LONG_FORM = 4
private const val CHECK_PREFIX = "DRCET_"
private const val LAYER_PREFIX = "BL_"

/** The checks that compare a board with its schematic. */
private val COMPARING = setOf(
    BoardCheck.DUPLICATE_FOOTPRINT,
    BoardCheck.EXTRA_FOOTPRINT,
    BoardCheck.MISSING_FOOTPRINT,
    BoardCheck.NET_CONFLICT,
    BoardCheck.DIFFERS_FROM_SYMBOL,
    BoardCheck.FIELD_DIFFERS_FROM_SYMBOL,
    BoardCheck.FOOTPRINT_FILTERS,
)

private val NEW_IN_11 = setOf(
    BoardCheck.SCALED_FOOTPRINT,
    BoardCheck.STUB_LENGTH,
    BoardCheck.RETURN_PATH,
    BoardCheck.NET_CHAIN_TUNING_PROFILES,
    BoardCheck.MALFORMED_MICROVIA_STACK_SPAN,
    BoardCheck.MICROVIA_STACK_NOT_FILLED,
    BoardCheck.MICROVIA_STACK_DEPTH,
    BoardCheck.HOLE_ASPECT_RATIO,
    BoardCheck.MICROVIA_CROSSES_CORE,
    BoardCheck.MICROVIA_SPANS_DIELECTRICS,
    BoardCheck.COPPER_OUTSIDE_BOARD,
)

/** What exclusions call the checks. */
private val NAMES: Map<BoardCheck, String> = mapOf(
    BoardCheck.UNCONNECTED to "UNCONNECTED_ITEMS",
    BoardCheck.SHORT to "SHORTING_ITEMS",
    BoardCheck.NOT_ALLOWED to "ALLOWED_ITEMS",
    BoardCheck.ON_BOARD_EDGE to "TEXT_ON_EDGECUTS",
    BoardCheck.CLEARANCE to "CLEARANCE",
    BoardCheck.CREEPAGE to "CREEPAGE",
    BoardCheck.TRACKS_CROSSING to "TRACKS_CROSSING",
    BoardCheck.EDGE_CLEARANCE to "EDGE_CLEARANCE",
    BoardCheck.ISOLATED_COPPER to "ISOLATED_COPPER",
    BoardCheck.STARVED_THERMAL to "STARVED_THERMAL",
    BoardCheck.DANGLING_VIA to "DANGLING_VIA",
    BoardCheck.DANGLING_TRACK to "DANGLING_TRACK",
    BoardCheck.HOLE_TO_HOLE to "DRILLED_HOLES_TOO_CLOSE",
    BoardCheck.HOLES_AT_ONE_PLACE to "DRILLED_HOLES_COLOCATED",
    BoardCheck.HOLE_CLEARANCE to "HOLE_CLEARANCE",
    BoardCheck.CONNECTION_WIDTH to "CONNECTION_WIDTH",
    BoardCheck.TRACK_WIDTH to "TRACK_WIDTH",
    BoardCheck.TRACK_ANGLE to "TRACK_ANGLE",
    BoardCheck.TRACK_SEGMENT_LENGTH to "TRACK_SEGMENT_LENGTH",
    BoardCheck.ANNULAR_WIDTH to "ANNULAR_WIDTH",
    BoardCheck.HOLE_SIZE to "DRILL_OUT_OF_RANGE",
    BoardCheck.VIA_DIAMETER to "VIA_DIAMETER",
    BoardCheck.PADSTACK to "PADSTACK",
    BoardCheck.PADSTACK_INVALID to "PADSTACK_INVALID",
    BoardCheck.MICROVIA_HOLE_SIZE to "MICROVIA_DRILL_OUT_OF_RANGE",
    BoardCheck.COURTYARDS_OVERLAP to "OVERLAPPING_FOOTPRINTS",
    BoardCheck.MISSING_COURTYARD to "MISSING_COURTYARD",
    BoardCheck.MALFORMED_COURTYARD to "MALFORMED_COURTYARD",
    BoardCheck.PLATED_HOLE_IN_COURTYARD to "PTH_IN_COURTYARD",
    BoardCheck.BARE_HOLE_IN_COURTYARD to "NPTH_IN_COURTYARD",
    BoardCheck.DISABLED_LAYER_ITEM to "DISABLED_LAYER_ITEM",
    BoardCheck.INVALID_OUTLINE to "INVALID_OUTLINE",
    BoardCheck.MISSING_FOOTPRINT to "MISSING_FOOTPRINT",
    BoardCheck.DUPLICATE_FOOTPRINT to "DUPLICATE_FOOTPRINT",
    BoardCheck.NET_CONFLICT to "NET_CONFLICT",
    BoardCheck.EXTRA_FOOTPRINT to "EXTRA_FOOTPRINT",
    BoardCheck.DIFFERS_FROM_SYMBOL to "SCHEMATIC_PARITY",
    BoardCheck.FIELD_DIFFERS_FROM_SYMBOL to "SCHEMATIC_FIELDS_PARITY",
    BoardCheck.FOOTPRINT_FILTERS to "FOOTPRINT_FILTERS",
    BoardCheck.NOT_IN_LIBRARY to "LIB_FOOTPRINT_ISSUES",
    BoardCheck.DIFFERS_FROM_LIBRARY to "LIB_FOOTPRINT_MISMATCH",
    BoardCheck.UNRESOLVED_VARIABLE to "UNRESOLVED_VARIABLE",
    BoardCheck.ASSERTION_FAILURE to "ASSERTION_FAILURE",
    BoardCheck.GENERIC_WARNING to "GENERIC_WARNING",
    BoardCheck.GENERIC_ERROR to "GENERIC_ERROR",
    BoardCheck.COPPER_SLIVER to "COPPER_SLIVER",
    BoardCheck.SILK_CLEARANCE to "SILK_CLEARANCE",
    BoardCheck.SILK_OVER_MASK to "SILK_MASK_CLEARANCE",
    BoardCheck.SILK_EDGE_CLEARANCE to "SILK_EDGE_CLEARANCE",
    BoardCheck.MASK_BRIDGE to "SOLDERMASK_BRIDGE",
    BoardCheck.TEXT_HEIGHT to "TEXT_HEIGHT",
    BoardCheck.LINE_WIDTH to "LINE_WIDTH",
    BoardCheck.LENGTH to "LENGTH_OUT_OF_RANGE",
    BoardCheck.SKEW to "SKEW_OUT_OF_RANGE",
    BoardCheck.VIA_COUNT to "VIA_COUNT_OUT_OF_RANGE",
    BoardCheck.PAIR_GAP to "DIFF_PAIR_GAP_OUT_OF_RANGE",
    BoardCheck.PAIR_UNCOUPLED to "DIFF_PAIR_UNCOUPLED_LENGTH_TOO_LONG",
    BoardCheck.FOOTPRINT to "FOOTPRINT",
    BoardCheck.FOOTPRINT_TYPE_MISMATCH to "FOOTPRINT_TYPE_MISMATCH",
    BoardCheck.PAD_WITHOUT_HOLE to "PAD_TH_WITH_NO_HOLE",
    BoardCheck.MIRRORED_TEXT_ON_FRONT_LAYER to "MIRRORED_TEXT_ON_FRONT_LAYER",
    BoardCheck.UNMIRRORED_TEXT_ON_BACK_LAYER to "NONMIRRORED_TEXT_ON_BACK_LAYER",
    BoardCheck.MISSING_TUNING_PROFILE to "MISSING_TUNING_PROFILE",
    BoardCheck.TUNING_PROFILE_TRACKS to "TUNING_PROFILE_IMPLICIT_RULES",
    BoardCheck.TRACK_ON_POST_MACHINED_LAYER to "TRACK_ON_POST_MACHINED_LAYER",
    BoardCheck.TRACK_OFF_VIA_CENTER to "TRACK_NOT_CENTERED_ON_VIA",
    BoardCheck.SCALED_FOOTPRINT to "FOOTPRINT_SCALED_WITH_PADS",
    BoardCheck.STUB_LENGTH to "NET_CHAIN_STUB_TOO_LONG",
    BoardCheck.RETURN_PATH to "NET_CHAIN_RETURN_PATH_BREAK",
    BoardCheck.NET_CHAIN_TUNING_PROFILES to "NET_CHAIN_TUNING_PROFILES",
    BoardCheck.MALFORMED_MICROVIA_STACK_SPAN to "MALFORMED_MICROVIA_STACK_SPAN",
    BoardCheck.MICROVIA_STACK_NOT_FILLED to "MICROVIA_STACK_NOT_FILLED",
    BoardCheck.MICROVIA_STACK_DEPTH to "MICROVIA_STACK_DEPTH",
    BoardCheck.HOLE_ASPECT_RATIO to "HOLE_ASPECT_RATIO",
    BoardCheck.MICROVIA_CROSSES_CORE to "MICROVIA_CROSSES_CORE",
    BoardCheck.MICROVIA_SPANS_DIELECTRICS to "MICROVIA_SPANS_DIELECTRICS",
    BoardCheck.COPPER_OUTSIDE_BOARD to "COPPER_OUTSIDE_BOARD",
)

private val CHECKS: Map<String, BoardCheck> = NAMES.entries.associate { it.value to it.key } +
    mapOf("TEXT_THICKNESS" to BoardCheck.LINE_WIDTH)

package dittotrace.schematic.files

import dittotrace.files.Json
import dittotrace.geometry.Point
import dittotrace.model.Severity
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.schematic.PinType
import dittotrace.schematic.SymbolParity
import dittotrace.schematic.checks.Check
import dittotrace.schematic.checks.CheckSettings
import dittotrace.schematic.checks.Exclusion
import dittotrace.schematic.checks.PinRules

/** Reads the parts of a `.kicad_pro` [file] that are about the checks of its schematic. */
fun checkSettings(file: Json.Object): CheckSettings {
    val checks = file["erc"] as? Json.Object ?: Json.Object(emptyMap())
    val schematic = file["schematic"] as? Json.Object ?: Json.Object(emptyMap())
    val severities = checks.members("rule_severities")
    return CheckSettings(
        severities = Check.entries.mapNotNull { check -> severities[check.key]?.let { check to severity(it) } }.toMap(),
        pinRules = pinRules(checks.list("pin_map")),
        grid =
        schematic.number("connection_grid_size")?.takeIf { it >= 1 }?.let { (it * UNITS_PER_MIL).toInt() } ?: CheckSettings.USUAL_GRID,
        parity = symbolParity(schematic),
        exclusions = checks.list("erc_exclusions").mapNotNull(::exclusion),
    )
}

private const val UNITS_PER_MIL = 254
internal const val NANOMETRES_PER_UNIT = 100

private val RULE_SEVERITIES = mapOf(0.0 to Severity.IGNORED, 1.0 to Severity.WARNING, 2.0 to Severity.ERROR, 3.0 to Severity.ERROR)

private fun severity(json: Json): Severity = when ((json as? Json.Text)?.value) {
    "ignore" -> Severity.IGNORED
    "warning" -> Severity.WARNING
    else -> Severity.ERROR
}

private fun pinRules(rows: List<Json>): PinRules {
    val types = PinType.entries
    if (rows.size != types.size) return PinRules.USUAL
    return types.zip(rows).fold(PinRules.USUAL) { rules, (a, row) ->
        val values = (row as? Json.Array)?.items?.takeIf { it.size == types.size } ?: return rules
        types.zip(values).fold(rules) { so, (b, value) ->
            RULE_SEVERITIES[(value as? Json.Number)?.value]?.let { so.with(a, b, it) } ?: so
        }
    }
}

private fun symbolParity(schematic: Json.Object): SymbolParity {
    val usual = SymbolParity()
    fun flag(name: String, otherwise: Boolean) = schematic.flag("compare_symbols.$name") ?: otherwise
    return SymbolParity(
        hasMissingFields = flag("missing_fields", usual.hasMissingFields),
        hasExtraFields = flag("extra_fields", usual.hasExtraFields),
        hasFieldTexts = flag("field_texts", usual.hasFieldTexts),
        hasFieldVisibility = flag("field_visibilities", usual.hasFieldVisibility),
        hasFieldStyle = flag("field_styles", usual.hasFieldStyle),
        hasFieldPositions = flag("field_positions", usual.hasFieldPositions),
        hasPinVisibility = flag("pin_name_number_visibilities", usual.hasPinVisibility),
        hasAlternatePins = flag("pin_alt_function_definitions", usual.hasAlternatePins),
        hasExcludedFromBoard = flag("exclude_from_board_flags", usual.hasExcludedFromBoard),
        hasNotFitted = flag("dnp_flags", usual.hasNotFitted),
        hasExcludedFromParts = flag("exclude_from_bom_flags", usual.hasExcludedFromParts),
        hasExcludedFromPositions = flag("exclude_from_position_file_flags", usual.hasExcludedFromPositions),
    )
}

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
    val check = NAMES[marker.text("error_type")] ?: return null

    fun path(name: String) = marker.list("$name.path").mapNotNull { ((it as? Json.Object)?.text("value"))?.let(Uuid::parse) }
        .ifEmpty { null }?.let(::UuidPath)

    // Numbers of 64 bits are written as texts.
    fun length(name: String) =
        ((marker.text("position.$name")?.toLongOrNull() ?: marker.whole("position.$name")?.toLong() ?: 0) / NANOMETRES_PER_UNIT).toInt()
    return Exclusion(
        check,
        Point(length("x_nm"), length("y_nm")),
        marker.list("items").mapNotNull { (it as? Json.Object)?.text("value")?.let(Uuid::parse) },
        path("sheet_specific_path"),
        listOfNotNull(path("main_item_sheet_path"), path("aux_item_sheet_path")),
        marker.text("child.text_value").orEmpty(),
        json.text("comment").orEmpty(),
    )
}

/** Reads `check|x|y|item|item`, which newer files have three paths after, each after a bar. */
private fun exclusion(text: String, comment: String): Exclusion? {
    val parts = text.split('|')
    if (parts.size != SHORT && parts.size != LONG) return null
    val check = Check.entries.find { it.key == parts[0] } ?: return null
    val first = Uuid.parse(parts[3])?.takeIf { it != Uuid.NIL }
    val isAboutText = first != null && (check == Check.NOTED_ERROR || check == Check.NOTED_WARNING || check == Check.UNRESOLVED_VARIABLE)
    val textOrId = parts[4]
    val second = Uuid.parse(textOrId)?.takeIf { it != Uuid.NIL && !isAboutText }
    val paths = parts.drop(SHORT).map { path -> path.split('/').mapNotNull(Uuid::parse).ifEmpty { null }?.let(::UuidPath) }
    return Exclusion(
        check,
        Point(parts[1].toIntOrNull() ?: 0, parts[2].toIntOrNull() ?: 0),
        listOfNotNull(first, second),
        paths.firstOrNull(),
        paths.drop(1).filterNotNull(),
        if (isAboutText && textOrId != Uuid.NIL.toString()) textOrId else "",
        comment,
    )
}

private const val SHORT = 5
private const val LONG = 8

/** What exclusions call the checks. */
internal val NAMES: Map<String?, Check> = mapOf(
    "DUPLICATE_SHEET_NAME" to Check.DUPLICATE_SHEET_NAME,
    "ENDPOINT_OFF_GRID" to Check.OFF_GRID,
    "PIN_NOT_CONNECTED" to Check.PIN_NOT_CONNECTED,
    "PIN_NOT_DRIVEN" to Check.PIN_NOT_DRIVEN,
    "POWERPIN_NOT_DRIVEN" to Check.POWER_NOT_DRIVEN,
    "HIERARCHICAL_LABEL" to Check.SHEET_PIN_MISMATCH,
    "NOCONNECT_CONNECTED" to Check.NO_CONNECT_CONNECTED,
    "NOCONNECT_NOT_CONNECTED" to Check.NO_CONNECT_LOOSE,
    "LABEL_NOT_CONNECTED" to Check.LABEL_LOOSE,
    "SIMILAR_LABELS" to Check.SIMILAR_LABELS,
    "SIMILAR_POWER" to Check.SIMILAR_POWER,
    "SIMILAR_LABEL_AND_POWER" to Check.SIMILAR_LABEL_AND_POWER,
    "SINGLE_GLOBAL_LABEL" to Check.SINGLE_GLOBAL_LABEL,
    "SAME_LOCAL_GLOBAL_LABEL" to Check.LOCAL_AND_GLOBAL_LABEL,
    "SAME_LOCAL_GLOBAL_POWER" to Check.LOCAL_AND_GLOBAL_POWER,
    "DIFFERENT_UNIT_FP" to Check.UNIT_FOOTPRINTS_DIFFER,
    "MISSING_POWER_INPUT_PIN" to Check.MISSING_POWER_INPUT,
    "MISSING_INPUT_PIN" to Check.MISSING_INPUT,
    "MISSING_BIDI_PIN" to Check.MISSING_BIDIRECTIONAL,
    "MISSING_UNIT" to Check.MISSING_UNIT,
    "DIFFERENT_UNIT_NET" to Check.UNIT_NETS_DIFFER,
    "DRIVER_CONFLICT" to Check.NAMES_CONFLICT,
    "BUS_ENTRY_CONFLICT" to Check.NOT_A_BUS_MEMBER,
    "BUS_TO_BUS_CONFLICT" to Check.BUSES_CONFLICT,
    "BUS_TO_NET_CONFLICT" to Check.BUS_WIRED_TO_NET,
    "GROUND_PIN_NOT_GROUND" to Check.GROUND_PIN_NOT_GROUND,
    "LABEL_SINGLE_PIN" to Check.LABEL_OF_ONE_PIN,
    "UNRESOLVED_VARIABLE" to Check.UNRESOLVED_VARIABLE,
    "UNDEFINED_NETCLASS" to Check.UNDEFINED_NET_CLASS,
    "SIMULATION_MODEL" to Check.SIMULATION_MODEL,
    "WIRE_DANGLING" to Check.WIRES_LOOSE,
    "LIB_SYMBOL_ISSUES" to Check.LIBRARY_SYMBOL_MISSING,
    "LIB_SYMBOL_MISMATCH" to Check.LIBRARY_SYMBOL_DIFFERS,
    "FOOTPRINT_LINK_ISSUES" to Check.FOOTPRINT_MISSING,
    "FOOTPRINT_FILTERS" to Check.FOOTPRINT_FILTERED,
    "UNANNOTATED" to Check.NOT_NUMBERED,
    "EXTRA_UNITS" to Check.EXTRA_UNIT,
    "DIFFERENT_UNIT_VALUE" to Check.UNIT_VALUES_DIFFER,
    "DUPLICATE_REFERENCE" to Check.DUPLICATE_REFERENCE,
    "FOUR_WAY_JUNCTION" to Check.FOUR_WAY_JUNCTION,
    "LABEL_MULTIPLE_WIRES" to Check.LABEL_ON_MANY_WIRES,
    "UNCONNECTED_WIRE_ENDPOINT" to Check.WIRE_END_LOOSE,
    "STACKED_PIN_SYNTAX" to Check.STACKED_PIN_SYNTAX,
    "PIN_MAP_BAD_PAD" to Check.PIN_MAP_UNKNOWN_PAD,
    "PIN_MAP_UNMAPPED_PIN" to Check.PIN_MAP_PIN_WITHOUT_PAD,
    "PIN_MAP_DUPLICATE_PAD" to Check.PIN_MAP_DUPLICATE_PAD,
    "PIN_MAP_STALE_PIN" to Check.PIN_MAP_UNKNOWN_PIN,
    "EMPTY_LABEL_NAME" to Check.EMPTY_LABEL,
    "VARIANT_SYMBOL_INVALID" to Check.VARIANT_SYMBOL_MISSING,
    "VARIANT_SYMBOL_INCOMPATIBLE" to Check.VARIANT_SYMBOL_DIFFERS,
    "DUPLICATE_PIN_ERROR" to Check.DUPLICATE_PINS,
    "PIN_TO_PIN_WARNING" to Check.PIN_CONFLICT_WARNING,
    "PIN_TO_PIN_ERROR" to Check.PIN_CONFLICT,
    "GENERIC_WARNING" to Check.NOTED_WARNING,
    "GENERIC_ERROR" to Check.NOTED_ERROR,
    "FIELD_NAME_WHITESPACE" to Check.FIELD_NAME_SPACE,
    "WIRED_IMPLICIT_POWER" to Check.WIRED_HIDDEN_POWER,
    "EMPTY_POWER_VALUE" to Check.EMPTY_POWER_VALUE,
    "DUPLICATE_SHEET_SUFFIX" to Check.DUPLICATE_SHEET_SUFFIX,
    "REF_SUFFIX_MISMATCH" to Check.REFERENCE_SUFFIX_MISMATCH,
).mapKeys { (name, _) -> "ERCET_$name" }

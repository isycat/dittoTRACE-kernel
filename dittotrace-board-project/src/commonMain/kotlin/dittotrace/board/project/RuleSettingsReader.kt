package dittotrace.board.project

import dittotrace.board.TeardropStyle
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.LeastSizes
import dittotrace.board.rules.RuleSettings
import dittotrace.board.rules.TuningLayer
import dittotrace.board.rules.TuningProfile
import dittotrace.board.rules.ViaDelay
import dittotrace.files.Json
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.model.Severity

/** Reads what a `.kicad_pro` [file] says about the rules of its board. */
fun ruleSettings(file: Json.Object): RuleSettings {
    val board = file["board.design_settings"] as? Json.Object ?: Json.Object(emptyMap())
    val rules = board["rules"] as? Json.Object ?: Json.Object(emptyMap())
    val usual = RuleSettings()
    val severities = board.members("rule_severities")
    return RuleSettings(
        least = leastSizes(rules),
        severities = severities(severities),
        maxError = rules.length("max_error", usual.maxError, LEAST_ERROR, 1.0),
        maskToCopper = rules.length("solder_mask_to_copper_clearance", usual.maskToCopper),
        keepsOuterFillets = board.flag("zones_allow_external_fillets") ?: usual.keepsOuterFillets,
        countsViaHeight = rules.flag("use_height_for_length_calcs") ?: usual.countsViaHeight,
        tuningProfiles = file.list("tuning_profiles.tuning_profiles_impedance_geometric").mapNotNull {
            (it as? Json.Object)?.let(::profile)
        },
        trackTeardrops = trackTeardrops(board),
        exclusions = exclusions(file),
    )
}

private const val NANOMETRES = 1e6
private const val WIDE = 25.0
private const val WIDEST = 100.0
private const val SMALL = 10.0
private const val LEAST_ERROR = 1e-4

/** Older versions wrote this where the clearance was not set. */
private const val LEAST_EDGE_CLEARANCE = -0.01

/** The length called [name], in millimetres in the file; the [usual] one where it is missing or not between [least] and [most]. */
private fun Json.Object.length(name: String, usual: Int, least: Double = 0.0, most: Double = WIDE): Int =
    number(name)?.takeIf { it in least..most }?.let { (it * NANOMETRES).rounded() } ?: usual

private fun leastSizes(rules: Json.Object): LeastSizes {
    val usual = LeastSizes()
    return LeastSizes(
        clearance = rules.length("min_clearance", usual.clearance),
        connection = rules.length("min_connection", usual.connection, most = WIDEST),
        trackWidth = rules.length("min_track_width", usual.trackWidth),
        viaRing = rules.length("min_via_annular_width", usual.viaRing),
        viaDiameter = rules.length("min_via_diameter", usual.viaDiameter),
        hole = rules.length("min_through_hole_diameter", usual.hole),
        microviaDiameter = rules.length("min_microvia_diameter", usual.microviaDiameter, most = SMALL),
        microviaHole = rules.length("min_microvia_drill", usual.microviaHole, most = SMALL),
        edgeClearance = rules.length("min_copper_edge_clearance", usual.edgeClearance, LEAST_EDGE_CLEARANCE),
        holeClearance = rules.length("min_hole_clearance", usual.holeClearance, most = WIDEST),
        holeToHole = rules.length("min_hole_to_hole", usual.holeToHole, most = SMALL),
        silkClearance = rules.length("min_silk_clearance", usual.silkClearance, -SMALL, WIDEST),
        silkTextHeight = rules.length("min_text_height", usual.silkTextHeight, most = WIDEST),
        silkLineWidth = rules.length("min_silk_line_width", rules.length("min_text_thickness", usual.silkLineWidth)),
        groove = rules.length("min_groove_width", usual.groove),
        spokes = rules.whole("min_resolved_spokes")?.takeIf { it in 0..99 } ?: usual.spokes,
    )
}

/** The style of teardrops between tracks, with what older files say about all teardrops at once. */
private fun trackTeardrops(board: Json.Object): TeardropStyle {
    fun entries(name: String) = board.list(name).filterIsInstance<Json.Object>()
    val old = entries("teardrop_options").fold(TeardropStyle.DEFAULT) { style, entry -> entry.changed(style) }
    return entries("teardrop_parameters").filter {
        it.text("td_target_name") == "td_track_end"
    }.fold(old) { style, entry -> entry.changed(style) }
}

private fun Json.Object.changed(style: TeardropStyle) = style.copy(
    isOn = flag("td_enabled") ?: style.isOn,
    lengthRatio = number("td_length_ratio") ?: style.lengthRatio,
    longest = number("td_maxlen")?.let { (it * NANOMETRES).rounded() } ?: style.longest,
    widthRatio = number("td_height_ratio") ?: style.widthRatio,
    widest = number("td_maxheight")?.let { (it * NANOMETRES).rounded() } ?: style.widest,
    isCurved = style.isCurved || (whole("td_curve_segcount") ?: 0) > 0,
    filterRatio = number("td_width_to_size_filter_ratio") ?: style.filterRatio,
    spansTwoTracks = flag("td_allow_use_two_tracks") ?: style.spansTwoTracks,
    isOnPadsInZones = flag("td_on_pad_in_zone") ?: style.isOnPadsInZones,
)

private fun severities(members: Map<String, Json>): Map<BoardCheck, Severity> {
    val severities = HashMap<BoardCheck, Severity>()
    for ((key, value) in members) {
        val check = BoardCheck.find(key) ?: continue
        // An older name counts only where the one of today is missing.
        if (key != check.key && check.key in members) continue
        severities[check] = when ((value as? Json.Text)?.value) {
            "ignore" -> Severity.IGNORED
            "warning" -> Severity.WARNING
            else -> Severity.ERROR
        }
    }
    fun switch(key: String, check: BoardCheck) = (members[key] as? Json.Flag)?.let {
        severities[check] = if (it.value) Severity.ERROR else Severity.IGNORED
    }
    switch("legacy_no_courtyard_defined", BoardCheck.MISSING_COURTYARD)
    switch("legacy_courtyards_overlap", BoardCheck.COURTYARDS_OVERLAP)
    return severities
}

private fun Json.Object.layer(name: String): Layer = Layer.ofFileName(text(name).orEmpty())

private fun profile(entry: Json.Object): TuningProfile? {
    val name = entry.text("profile_name") ?: return null
    return TuningProfile(
        name,
        isPair = entry.whole("type") == 1,
        impedance = entry.number("target_impedance") ?: 0.0,
        frequency = entry.number("frequency") ?: 1e9,
        layers = entry.list("layer_entries").filterIsInstance<Json.Object>().map {
            TuningLayer(
                it.layer("signal_layer"),
                it.whole("width") ?: 0,
                it.whole("diff_pair_gap") ?: 0,
                it.whole("delay") ?: 0,
                it.layer("top_reference_layer"),
                it.layer("bottom_reference_layer"),
            )
        },
        isInTime = entry.flag("enable_time_domain_tuning") == true,
        seesMask = entry.flag("model_solder_mask") == true,
        viaDelay = entry.whole("via_prop_delay") ?: 0,
        viaDelays = entry.list("via_overrides").filterIsInstance<Json.Object>().map {
            val delay = it.whole("delay") ?: 0
            ViaDelay(
                it.layer("signal_layer_from"),
                it.layer("signal_layer_to"),
                it.layer("via_layer_from"),
                it.layer("via_layer_to"),
                delay,
            )
        },
        bridgeDelay = entry.whole("net_chain_bridge_prop_delay") ?: 0,
    )
}

package dittotrace.settings.format

import dittotrace.files.Json
import dittotrace.model.Layer

internal const val DESIGN = "board.design_settings."

/** The least that a board may have, whatever its rules say. */
@Suppress("MagicNumber")
internal object LeastTable : SettingTable() {
    init {
        length("min_clearance", "clearance", 0)
        length("min_connection", "connection", 0)
        length("min_track_width", "track", 200_000)
        length("min_via_annular_width", "ring", 100_000)
        length("min_via_diameter", "via", 500_000)
        length("min_through_hole_diameter", "hole", 300_000)
        length("min_microvia_diameter", "microvia", 200_000)
        length("min_microvia_drill", "microvia hole", 100_000)
        length("min_copper_edge_clearance", "edge clearance", 500_000)
        length("min_hole_clearance", "hole clearance", 250_000)
        length("min_hole_to_hole", "hole to hole", 250_000)
        length("min_silk_clearance", "silk clearance", 0)
        length("min_text_height", "silk text height", 800_000)
        length("min_silk_line_width", "silk line", 80_000)
        length("min_groove_width", "groove", 0)
        whole("min_resolved_spokes", "spokes", 2)
        length("solder_mask_to_copper_clearance", "mask to copper", 0)
        length("max_error", "roundness", 5_000)
        flag("use_height_for_length_calcs", "vias count in lengths", true)
    }
}

internal const val CLASSES = "net_settings.classes"

/** What a net class is on one board. */
internal object ClassSizeTable : SettingTable() {
    init {
        length("clearance", "clearance")
        length("track_width", "track")
        length("via_diameter", "via")
        length("via_drill", "hole")
        length("microvia_diameter", "microvia")
        length("microvia_drill", "microvia-hole")
        length("buried_via_diameter", "buried-via")
        length("buried_via_drill", "buried-via-hole")
        length("diff_pair_width", "pair")
        length("diff_pair_gap", "pair-gap")
        length("diff_pair_via_gap", "pair-via-gap")
        flag("narrow_at_pads", "narrow-at-pads")
        flag("equal_lengths", "equal")
        length("equal_within", "equal-within")
        whole("equal_within_delay", "equal-within-delay")
        flag("equal_in_pairs", "equal-in-pairs")
        length("equal_within_pairs", "equal-within-pairs")
        whole("equal_within_pairs_delay", "equal-within-pairs-delay")
        flag("equal_delays", "equal-delays")
        flag("equal_through_parts", "equal-through-parts")
        text("tuning_profile", "tuning")
    }
}

/** Sizes that a board has for tracks to be chosen from. */
internal val VIA_SIZE = SettingLine(
    SettingTable().apply { length("drill", "hole") },
    SettingTable().apply { length("diameter", "size") },
)

internal val PAIR_SIZE = SettingLine(
    SettingTable().apply {
        length("gap", "gap")
        length("via_gap", "via-gap")
    },
    SettingTable().apply { length("width", "width") },
)

/** How new teardrops are, by what they are at. */
@Suppress("MagicNumber")
internal val TEARDROP = SettingLine(
    SettingTable().apply {
        flag("td_enabled", "on", false)
        number("td_length_ratio", "length", 0.5)
        length("td_maxlen", "longest", 1_000_000)
        number("td_height_ratio", "width", 1.0)
        length("td_maxheight", "widest", 2_000_000)
        whole("td_curve_segcount", "curves", 0)
        number("td_width_to_size_filter_ratio", "up-to", 0.9)
        flag("td_allow_use_two_tracks", "over-two-tracks", true)
        flag("td_on_pad_in_zone", "on-pads-in-areas", false)
    },
)

internal val TEARDROP_PLACES = mapOf("round" to "td_round_shape", "corners" to "td_rect_shape", "track ends" to "td_track_end")

internal const val PROFILES = "tuning_profiles.tuning_profiles_impedance_geometric"

/** What the nets of a tuning profile are tuned to. Delays are in attoseconds for each millimetre. */
@Suppress("MagicNumber")
internal val PROFILE = SettingLine(
    SettingTable().apply {
        choice("type", "of", listOf("single", "pair"), 0)
        number("target_impedance", "impedance", 0.0)
        number("frequency", "frequency", 1e9)
        flag("enable_time_domain_tuning", "in-time", false)
        flag("generate_drc_rules", "makes-rules", false)
        flag("model_solder_mask", "with-mask", false)
        whole("via_prop_delay", "via-delay", 0)
        whole("net_chain_bridge_prop_delay", "bridge-delay", 0)
    },
)

internal val PROFILE_LAYER = SettingLine(
    SettingTable().apply {
        length("width", "width", 0, unit = 1.0)
        length("diff_pair_gap", "gap", 0, unit = 1.0)
        whole("delay", "delay", 0)
        layer("top_reference_layer", "above", Layer.UNDEFINED)
        layer("bottom_reference_layer", "below", Layer.UNDEFINED)
    },
    SettingTable().apply { layer("signal_layer", "layer") },
)

internal val PROFILE_VIA = SettingLine(
    SettingTable().apply {
        layer("via_layer_from", "via-from")
        layer("via_layer_to", "via-to")
        whole("delay", "delay", 0)
    },
    SettingTable().apply {
        layer("signal_layer_from", "from")
        layer("signal_layer_to", "to")
    },
)

/** Whether a class of the board says something of equal lengths, which only newer files can. */
val BoardSettings.hasEqualLengths: Boolean
    get() = settings.list(CLASSES).any { entry -> entry is Json.Object && entry.members.keys.any { it.startsWith("equal_") } }

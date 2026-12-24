package dittotrace.board.rules

/** What a rule can limit, by the [word] rule files have for it. A constraint on [isForOne] is about one item, and not about two. */
enum class ConstraintKind(val word: String, val isForOne: Boolean = false, val measure: Measure = Measure.LENGTH) {
    CLEARANCE("clearance"),
    CREEPAGE("creepage"),
    HOLE_CLEARANCE("hole_clearance"),
    HOLE_TO_HOLE("hole_to_hole"),
    EDGE_CLEARANCE("edge_clearance"),
    HOLE_SIZE("hole_size", isForOne = true),
    COURTYARD_CLEARANCE("courtyard_clearance"),
    SILK_CLEARANCE("silk_clearance"),
    TEXT_HEIGHT("text_height", isForOne = true),
    LINE_WIDTH("line_width", isForOne = true),
    TRACK_WIDTH("track_width"),
    TRACK_SEGMENT_LENGTH("track_segment_length", isForOne = true),
    TRACK_ANGLE("track_angle", measure = Measure.DEGREES),
    CONNECTION_WIDTH("connection_width"),
    ANNULAR_WIDTH("annular_width", isForOne = true),
    ZONE_CONNECTION("zone_connection", measure = Measure.NONE),
    THERMAL_GAP("thermal_relief_gap"),
    SPOKE_WIDTH("thermal_spoke_width"),
    LEAST_SPOKES("min_resolved_spokes", measure = Measure.COUNT),
    MASK_EXPANSION("solder_mask_expansion", isForOne = true),
    MASK_SLIVER("solder_mask_sliver"),
    PASTE_MARGIN("solder_paste_abs_margin", isForOne = true),
    PASTE_MARGIN_RATIO("solder_paste_rel_margin", isForOne = true),
    DISALLOW("disallow", isForOne = true, measure = Measure.NONE),
    VIA_DIAMETER("via_diameter", isForOne = true),
    VIA_DANGLING("via_dangling", isForOne = true, measure = Measure.COUNT),
    BRIDGED_MASK("bridged_mask", isForOne = true, measure = Measure.COUNT),
    LENGTH("length", isForOne = true, measure = Measure.LENGTH_OR_TIME),
    CHAIN_LENGTH("net_chain_length", isForOne = true, measure = Measure.LENGTH_OR_TIME),
    STUB_LENGTH("stub_length", isForOne = true, measure = Measure.LENGTH_OR_TIME),
    RETURN_PATH("return_path", isForOne = true, measure = Measure.NONE),
    SKEW("skew", isForOne = true, measure = Measure.LENGTH_OR_TIME),
    PAIR_GAP("diff_pair_gap"),
    PAIR_UNCOUPLED("diff_pair_uncoupled"),
    VIA_COUNT("via_count", isForOne = true, measure = Measure.COUNT),
    MICROVIA_STACK_DEPTH("microvia_stack_depth", isForOne = true, measure = Measure.COUNT),
    HOLE_ASPECT_RATIO("hole_aspect_ratio", isForOne = true, measure = Measure.RATIO),
    PHYSICAL_CLEARANCE("physical_clearance"),
    PHYSICAL_HOLE_CLEARANCE("physical_hole_clearance"),
    ASSERTION("assertion", isForOne = true, measure = Measure.NONE),
    ;

    /** What the values of a constraint are: nanometres, attoseconds, degrees, numbers, or thousandths of a ratio. */
    enum class Measure { NONE, LENGTH, LENGTH_OR_TIME, DEGREES, COUNT, RATIO }

    /** Whether a condition on pairs may ask about the partner of the net where the constraint is on one item. */
    internal val asksForPartner: Boolean get() = this == PAIR_GAP || this == LENGTH || this == CHAIN_LENGTH || this == SKEW

    companion object {
        private val BY_WORD = entries.associateBy { it.word } + mapOf(
            "text_thickness" to LINE_WIDTH,
            "mechanical_clearance" to PHYSICAL_CLEARANCE,
            "mechanical_hole_clearance" to PHYSICAL_HOLE_CLEARANCE,
            "hole" to HOLE_SIZE,
        )

        /** The kind that rule files call [word], also by its older names. */
        fun find(word: String): ConstraintKind? = BY_WORD[word]
    }
}

package dittotrace.board.rules

/** A rule file as KiCad 10 reads it. Rules with the names in [dropped] are only comments in its [text]. */
class OlderRuleFile(val text: String, val dropped: List<String>)

/**
 * The rule file [text] for KiCad 10, which gives up all rules where it does not know a word in one. Rules with such words are made
 * comments, and all others stay as they are written.
 */
fun ruleFileForKicad10(text: String): OlderRuleFile {
    val result = StringBuilder()
    val dropped = ArrayList<String>()
    var done = 0
    for (block in RuleBlocks(text).read()) {
        result.append(text, done, block.start)
        done = block.end
        val body = text.substring(block.start, block.end)
        when {
            block.head == "version" -> result.append("(version 1)")
            block.isKnown -> result.append(block.renamed(body))
            else -> {
                dropped += block.name
                if (result.isNotEmpty() && result.last() != '\n') result.append('\n')
                result.append("# Not supported by KiCad 10.0:\n").append(body.prependIndent("# "))
                // What follows on the same line is no part of the comment.
                if (text.getOrNull(done) != '\n' && text.getOrNull(done) != '\r') result.append('\n')
            }
        }
    }
    return OlderRuleFile(result.append(text, done, text.length).toString(), dropped)
}

/** A list at the outermost level of a rule file, from [start] to [end], with the [words] that a reader has to know. */
internal class RuleBlock(val start: Int) {
    var end = start
    var head = ""
    var name = ""
    val words = ArrayList<String>()
    val conditions = ArrayList<String>()

    /** Where a line width is named. KiCad 10 has another word for it. */
    val lineWidths = ArrayList<Int>()

    val isKnown: Boolean get() = words.all { it in WORDS } && conditions.all(::isKnown)

    private fun isKnown(condition: String): Boolean {
        val plain = condition.replace(QUOTED, "''").lowercase()
        return CALLS.findAll(plain).all { it.groupValues[1] in FUNCTIONS } &&
            PROPERTY_NAMES.findAll(plain).all { it.groupValues[1] in PROPERTIES } &&
            !OF_PARENT.containsMatchIn(plain)
    }

    fun renamed(body: String): String = lineWidths.asReversed().fold(body) { text, at ->
        text.replaceRange(at - start, at - start + ConstraintKind.LINE_WIDTH.word.length, OLD_LINE_WIDTH)
    }

    private companion object {
        val QUOTED = Regex("""'(\\.|[^'\\])*'""")
        val CALLS = Regex("""([a-z_]\w*)\s*\(""")
        val PROPERTY_NAMES = Regex("""\.\s*([a-z_]\w*)\b(?!\s*\()""")
        val OF_PARENT = Regex("""\.\s*parent\s*\.""")
    }
}

/** Finds the lists of a rule file. */
internal class RuleBlocks(private val text: String) {
    private val blocks = ArrayList<RuleBlock>()

    /** The first words of the lists that are open. */
    private val open = ArrayList<String>()

    /** How many words the innermost list has had. */
    private var count = 0

    fun read(): List<RuleBlock> {
        for (match in TOKEN.findAll(text)) {
            val token = match.groupValues[1]
            when {
                token.isEmpty() -> {}
                token == "(" -> open(match.range.first)
                token == ")" -> close(match.range.last + 1)
                blocks.isNotEmpty() && open.isNotEmpty() -> word(token, match.groups[1]?.range?.first ?: match.range.first)
            }
        }
        return blocks.filter { it.end > it.start }
    }

    private fun open(at: Int) {
        if (open.isEmpty()) blocks += RuleBlock(at)
        open += ""
        count = 0
    }

    private fun close(end: Int) {
        if (open.isEmpty()) return
        open.removeLast()
        if (open.isEmpty()) blocks.last().end = end
        count = 2
    }

    private fun word(token: String, at: Int) {
        val block = blocks.last()
        val isQuoted = token[0] == '"'
        val word = if (isQuoted) token.substring(1, token.length - 1) else token
        val list = open.last()
        count++
        when {
            count == 1 -> {
                open[open.lastIndex] = word
                if (open.size == 1) block.head = word
                block.words += word
            }
            list == "rule" && count == 2 -> block.name = word
            list == "constraint" && count == 2 -> kind(word, at + if (isQuoted) 1 else 0, block)
            list == "condition" || list == "assertion" -> block.conditions += word
            list in FREE || word[0].isDigit() || word[0] in "-." -> {}
            else -> block.words += word
        }
    }

    private fun kind(word: String, at: Int, block: RuleBlock) {
        if (word == ConstraintKind.LINE_WIDTH.word) block.lineWidths += at else block.words += word
        if (word in SPEAKING) open[open.lastIndex] = word
    }

    private companion object {
        /** A comment that takes a line, which has no group, or else a bracket, a text or a word. */
        val TOKEN = Regex("""^[ \t]*#.*$|([()]|"(?:\\.|[^"\\])*"|[^\s()"]+)""", RegexOption.MULTILINE)

        /** Lists that hold names or measures. */
        val FREE = setOf("layer", "min", "max", "opt", "version")

        /** Kinds of constraints that say how what follows is read. */
        val SPEAKING = setOf("assertion", "disallow", "zone_connection")
    }
}

private const val OLD_LINE_WIDTH = "text_thickness"

private fun setOfWords(text: String) = text.trim().split(Regex("""\s+""")).toSet()

/** What rules of KiCad 10 are written with. */
private val WORDS = setOfWords(
    """
    annular_width assertion assign_component_class blind_via board_edge bridged_mask buried_via clearance condition
    connection_width constraint courtyard_clearance creepage diff_pair_gap diff_pair_uncoupled disallow edge_clearance error
    exclusion footprint graphic hole hole_clearance hole_size hole_to_hole ignore inner layer length max
    mechanical_clearance mechanical_hole_clearance micro_via min min_resolved_spokes none npth opt outer pad
    physical_clearance physical_hole_clearance pth rule severity silk_clearance skew solder_mask_expansion
    solder_mask_sliver solder_paste_abs_margin solder_paste_rel_margin solid text text_height text_thickness
    thermal_relief_gap thermal_reliefs thermal_spoke_width through_via track track_angle track_segment_length track_width
    version via via_count via_dangling via_diameter warning within_diff_pairs zone zone_connection
    """,
)

private val FUNCTIONS = setOfWords(
    """
    enclosedbyarea existsonlayer fromto getfield hascomponentclass hasexactnetclass hasnetclass indiffpair insidearea
    insidebackcourtyard insidecourtyard insidefrontcourtyard intersectsarea intersectsbackcourtyard intersectscourtyard
    intersectsfrontcourtyard isblindburiedvia isblindvia isburiedvia iscoupleddiffpair ismicrovia isplated memberof
    memberoffootprint memberofgroup memberofsheet memberofsheetorchildren
    """,
)

private val PROPERTIES = setOfWords(
    """
    allow_teardrops_to_span_two_tracks arrow_direction associated_layer auto_thickness back_covering back_plugging
    back_tenting backdrill_mode barcode_type best_length_ratio best_width_ratio bold border border_style border_width
    bottom_backdrill_size bottom_counterbore_depth bottom_countersink_angle capping cell_separators center_x center_y
    clearance clearance_override column_width component_class componentclass copper_layers corner_radius corner_radius_ratio
    corner_radius_size crossbar_height curved_teardrops diameter do_not_populate enable enable_teardrops end_x end_y
    error_correction exclude_from_bill_of_materials exclude_from_position_files exempt_from_courtyard_requirement
    extension_line_overshoot external_border fabrication_property fill fill_mode filling font front_covering front_plugging
    front_tenting hatch_gap hatch_minimum_hole_ratio hatch_width header_border height hole hole_shape hole_size_x
    hole_size_y horizontal_justification hyperlink initial_side italic keep_aligned_with_dimension keep_out_footprints
    keep_out_pads keep_out_tracks keep_out_vias keep_out_zone_fills keep_upright keywords knockout layer layer_bottom
    layer_top leader_length library_description library_link line_style line_width locked margin_bottom margin_left
    margin_right margin_top margin_x margin_y max_amplitude max_length max_width max_width_ratio min_amplitude min_spacing
    minimum_width mirrored name net net_class netclass netname not_in_schematic number_box orientation override_custom_rules
    override_text pad_connections pad_number pad_shape pad_to_die_delay pad_to_die_length pad_type parent pin_name pin_type
    position_x position_y precision prefer_zone_connections prefix radius reference remove_islands rounded row_height
    row_separators scale separators_style separators_width shape show_text size size_x size_y smoothing_amount
    smoothing_effort soldermask soldermask_margin_override solderpaste_margin_override solderpaste_margin_ratio_override
    source_name source_type start_x start_y suffix suppress_trailing_zeroes target_delay target_length target_skew
    target_skew_delay text text_frame text_size thermal_relief_gap thermal_relief_spoke_angle thermal_relief_spoke_width
    thermal_spoke_template thickness top_backdrill_size top_counterbore_depth top_countersink_angle transform_offset_x
    transform_offset_y tuning_mode type units units_format update_order vertical_justification via_type visible width
    zone_connection_style
    """,
)

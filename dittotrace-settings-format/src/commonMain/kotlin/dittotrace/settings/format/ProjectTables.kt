package dittotrace.settings.format

/** What a net class is on all boards and in the schematic. */
internal object ClassLookTable : SettingTable() {
    init {
        whole("priority", "priority")
        length("wire_width", "wire", unit = MIL)
        length("bus_width", "bus", unit = MIL)
        choice("line_style", "style", listOf("usual", "solid", "dashed", "dotted", "dash-dot", "dash-dot-dot"), null, first = -1)
        color("schematic_color", "color")
        color("pcb_color", "board-color")
    }
}

internal const val SCHEMATIC = "schematic."

/** How new parts get their references. */
@Suppress("MagicNumber")
internal object NumberingTable : SettingTable() {
    init {
        choice("annotation.sort_order", "order", listOf("across", "down"), 0)
        choice("annotation.method", "start", listOf("after-first", "sheet-hundreds", "sheet-thousands"), 0)
        whole("annotate_start_num", "first", 0)
        flag("reuse_designators", "takes free ones", true)
        flag("annotation.reused_sheet_suffixes", "sheets have suffixes", false)
        whole("subpart_id_separator", "before unit", 0)
        whole("subpart_first_id", "first unit", 'A'.code)
    }
}

/** How sheets are drawn. */
@Suppress("MagicNumber")
internal object SheetLookTable : SettingTable() {
    init {
        length("drawing.default_line_thickness", "line", 152_400, MIL)
        number("drawing.text_offset_ratio", "text offset", 0.15)
        number("drawing.label_size_ratio", "label margin", 0.375)
        length("drawing.pin_symbol_size", "pin marks", 635_000, MIL)
        whole("drawing.junction_size_choice", "dots", 3)
        whole("drawing.hop_over_size_choice", "hops", 0)
        flag("drawing.show_dnp_markers", "marks not fitted", true)
        number("drawing.dashed_lines_dash_length_ratio", "dash", 12.0)
        number("drawing.dashed_lines_gap_length_ratio", "gap", 3.0)
        text("drawing.intersheets_ref_prefix", "before pages", "[")
        text("drawing.intersheets_ref_suffix", "after pages", "]")
        flag("drawing.intersheets_ref_own_page", "own page", true)
        flag("drawing.intersheets_ref_short", "short page lists", false)
        length("connection_grid_size", "grid", 1_270_000, MIL)
    }
}

/** What is looked at when a symbol is compared with its library. */
internal object SameSymbolTable : SettingTable() {
    init {
        flag("missing_fields", "missing fields", true)
        flag("extra_fields", "extra fields", false)
        flag("field_texts", "texts of fields", true)
        flag("field_visibilities", "hidden fields", false)
        flag("field_styles", "looks of fields", false)
        flag("field_positions", "places of fields", false)
        flag("pin_name_number_visibilities", "hidden pin texts", false)
        flag("pin_alt_function_definitions", "other uses of pins", true)
        flag("exclude_from_board_flags", "left out of boards", true)
        flag("dnp_flags", "not fitted", false)
        flag("exclude_from_bom_flags", "left out of parts lists", false)
        flag("exclude_from_position_file_flags", "left out of placement", true)
    }
}

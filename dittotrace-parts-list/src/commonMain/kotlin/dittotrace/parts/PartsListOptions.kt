package dittotrace.parts

import dittotrace.files.Json
import dittotrace.schematic.FieldKind

/** A column of a parts list: the name of a field, or a variable such as [QUANTITY]. */
data class PartsColumn(
    val name: String,
    val title: String = name.removeSurrounding("\${", "}"),
    val isShown: Boolean = true,
    /** Whether parts have to be alike in this column to share a line. */
    val isGrouping: Boolean = false,
    /** Fields that speak for a part where the one called [name] is missing or empty, the first of them that has a text. */
    val otherNames: List<String> = emptyList(),
    /** Whether the name of the library is left out, so that `Package_SO:SOIC-8` is shown as `SOIC-8`. */
    val isWithoutLibrary: Boolean = false,
) {
    companion object {
        val REFERENCE: String = checkNotNull(FieldKind.REFERENCE.fixedName)
        const val QUANTITY: String = "\${QUANTITY}"
        const val ITEM_NUMBER: String = "\${ITEM_NUMBER}"
        const val NOT_FITTED: String = "\${DNP}"
        const val NOT_IN_PARTS: String = "\${EXCLUDE_FROM_BOM}"
        const val NOT_ON_BOARD: String = "\${EXCLUDE_FROM_BOARD}"
        const val NOT_IN_SIMULATION: String = "\${EXCLUDE_FROM_SIM}"
        const val NOT_IN_POSITIONS: String = "\${EXCLUDE_FROM_POS_FILES}"
    }
}

/** What a parts list shows and how it is ordered. */
data class PartsListOptions(
    val columns: List<PartsColumn>,
    val sortedBy: String = PartsColumn.REFERENCE,
    val isAscending: Boolean = true,
    /** Only parts with this text are listed. It can have `*` and `?`, or be a regular expression as `/R[12]/`. */
    val filter: String = "",
    val filterScope: FilterScope = FilterScope.REFERENCE,
    /** Whether the same parts are on one line, as the columns say. */
    val isGrouped: Boolean = true,
    val withoutUnfitted: Boolean = false,
    /** Whether parts are listed that the design leaves out of parts lists. */
    val withExcluded: Boolean = false,
    /** The column that tells alone which parts are the same, for all parts that have a text there. The number to order a part by does. */
    val tellingColumn: String? = null,
    /** How many parts a line has at most. More of the same go on further lines. */
    val mostOnLine: Int = Int.MAX_VALUE,
) {
    /** Where the text of a filter is looked for. */
    enum class FilterScope { REFERENCE, SHOWN_COLUMNS, ALL_COLUMNS }

    companion object {
        /** The usual list, with parts on one line that have the same value and footprint and are all fitted or all not. */
        val USUAL: PartsListOptions = PartsListOptions(
            listOf(
                PartsColumn(PartsColumn.REFERENCE),
                PartsColumn("Value", isGrouping = true),
                PartsColumn("Datasheet"),
                PartsColumn("Footprint", isGrouping = true),
                PartsColumn(PartsColumn.QUANTITY, "Qty"),
                PartsColumn(PartsColumn.NOT_FITTED, "DNP", isGrouping = true),
            ),
        )

        /** Reads the options that a project keeps in its list of parts list presets. */
        fun of(preset: Json.Object): PartsListOptions = PartsListOptions(
            columns = preset.list("fields_ordered").filterIsInstance<Json.Object>().map {
                val name = it.text("name").orEmpty()
                PartsColumn(name, it.text("label") ?: name, it.flag("show") ?: true, it.flag("group_by") ?: false)
            },
            sortedBy = preset.text("sort_field") ?: PartsColumn.REFERENCE,
            isAscending = preset.flag("sort_asc") ?: true,
            filter = preset.text("filter_string").orEmpty(),
            filterScope = FilterScope.entries.getOrElse(preset.whole("filter_scope") ?: 0) { FilterScope.REFERENCE },
            isGrouped = preset.flag("group_symbols") ?: false,
            withoutUnfitted = preset.flag("exclude_dnp") ?: false,
            withExcluded = preset.flag("include_excluded_from_bom") ?: false,
        )
    }
}

/** How a parts list is written as text. */
data class PartsTextFormat(
    val columnMark: String = ",",
    /** What stands around each text; doubled within one. */
    val quote: String = "\"",
    val referenceMark: String = ",",
    /** What stands for the references between two, as in `R1-R4`. Where empty, each is written out. */
    val rangeMark: String = "",
    val keepsTabs: Boolean = false,
    val keepsLineBreaks: Boolean = false,
    val hasByteOrderMark: Boolean = false,
) {
    companion object {
        val COMMAS: PartsTextFormat = PartsTextFormat()
        val TABS: PartsTextFormat = PartsTextFormat(columnMark = "\t", quote = "")
        val SEMICOLONS: PartsTextFormat = PartsTextFormat(columnMark = ";", quote = "'")

        /** Reads the format that a project keeps in its list of parts list format presets. */
        fun of(preset: Json.Object): PartsTextFormat = PartsTextFormat(
            columnMark = preset.text("field_delimiter").orEmpty(),
            quote = preset.text("string_delimiter").orEmpty(),
            referenceMark = preset.text("ref_delimiter").orEmpty(),
            rangeMark = preset.text("ref_range_delimiter").orEmpty(),
            keepsTabs = preset.flag("keep_tabs") ?: false,
            keepsLineBreaks = preset.flag("keep_line_breaks") ?: false,
            hasByteOrderMark = preset.flag("include_byte_order_mark") ?: false,
        )
    }
}

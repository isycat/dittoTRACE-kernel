package dittotrace.schematic

import dittotrace.model.UuidPath

/**
 * What a symbol is on one of the sheets that show it. [path] goes from the top sheet to the sheet the symbol is on, and
 * [project] is the design it belongs to: a file can be used in many.
 */
data class SymbolInstance(
    val path: UuidPath,
    val reference: String,
    val unit: Int = 1,
    val project: String = "",
    val variants: Map<String, Variant> = emptyMap(),

    /** Whether [reference] is one that a sheet's suffix was meant to be part of, and is not. */
    val lacksSuffix: Boolean = false,
)

/** What a sheet is where [path] leads to the sheet it is drawn on. */
data class SheetInstance(val path: UuidPath, val page: String, val project: String = "", val variants: Map<String, Variant> = emptyMap())

/** How an area differs in the variants of the design, on one of the sheets that show it. */
data class AreaInstance(val path: UuidPath, val project: String, val variants: Map<String, Variant>)

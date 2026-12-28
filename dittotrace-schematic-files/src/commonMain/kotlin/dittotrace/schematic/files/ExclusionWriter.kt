package dittotrace.schematic.files

import dittotrace.files.Json
import dittotrace.model.UuidPath
import dittotrace.schematic.checks.Check
import dittotrace.schematic.checks.Exclusion

private val NAMES_OF_CHECKS = NAMES.entries.associate { (name, check) -> check to name }

/** This `.kicad_pro` file with [exclusions] as the faults that are accepted, in place of those that it has. */
fun Json.Object.withSchematicExclusions(exclusions: List<Exclusion>): Json.Object =
    with("erc.erc_exclusions", Json.Array(exclusions.map(::json)))

private fun texts(vararg members: Pair<String, String>) = Json.Object(members.associate { it.first to Json.Text(it.second) })

private fun json(path: UuidPath) = Json.Object(mapOf("path" to Json.Array(path.steps.map { texts("value" to it.toString()) })))

private fun json(exclusion: Exclusion): Json {
    val marker = LinkedHashMap<String, Json>()
    marker["error_type"] = Json.Text(checkNotNull(NAMES_OF_CHECKS[exclusion.check]))
    marker["marker_type"] = Json.Text("MT_ERC")

    // Numbers of 64 bits are written as texts.
    fun length(units: Int) = (units.toLong() * NANOMETRES_PER_UNIT).toString()
    marker["position"] = texts("x_nm" to length(exclusion.at.x), "y_nm" to length(exclusion.at.y))
    marker["items"] = Json.Array(exclusion.items.map { texts("value" to it.toString()) })
    exclusion.sheet?.let { marker["sheet_specific_path"] = json(it) }
    exclusion.itemSheets.getOrNull(0)?.let { marker["main_item_sheet_path"] = json(it) }
    exclusion.itemSheets.getOrNull(1)?.let { marker["aux_item_sheet_path"] = json(it) }
    if (exclusion.childText.isNotEmpty()) marker["child"] = texts("text_value" to exclusion.childText)
    val members = linkedMapOf<String, Json>("marker" to Json.Object(marker))
    if (exclusion.comment.isNotEmpty()) members["comment"] = Json.Text(exclusion.comment)
    return Json.Object(members)
}

/** What a project of KiCad says of the sheets at the top of a schematic. */
fun Json.Object.withTopSheets(sheets: List<TopSheetFile>): Json.Object = with(
    "schematic.top_level_sheets",
    Json.Array(sheets.map { texts("filename" to it.file, "name" to it.name, "uuid" to it.id.toString()) }),
)

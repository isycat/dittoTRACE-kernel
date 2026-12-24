package dittotrace.board.project

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.rules.ComponentClassRule
import dittotrace.board.rules.RuleCondition
import dittotrace.files.Json

/**
 * The rules by which a `.kicad_pro` [file] puts the footprints of [board] in classes. None of them counts where one can not be read,
 * so then there are none.
 */
fun componentClassRules(file: Json.Object, board: Board): List<ComponentClassRule> {
    val settings = file["component_class_settings"] as? Json.Object ?: return emptyList()
    val rules = settings.list("assignments").map { entry ->
        val name = (entry as? Json.Object)?.text("component_class").orEmpty()
        if (name.isEmpty()) return emptyList()
        rule(name, condition(entry as Json.Object)) ?: return emptyList()
    }
    return if (settings.flag("sheet_component_classes.enabled") == true) rules + ofSheets(board) else rules
}

private fun rule(name: String, condition: String): ComponentClassRule? {
    if (condition.isEmpty()) return ComponentClassRule(name, null)
    return RuleCondition.parse(condition).takeIf {
        it.condition != null && it.doubts.isEmpty()
    }?.let { ComponentClassRule(name, it.condition) }
}

/** Each sheet but the first makes a class of the footprints for its symbols. */
private fun ofSheets(board: Board): List<ComponentClassRule> = board.all<Footprint>().map { it.origin.sheetName }.toSet()
    .filter { it.isNotEmpty() && it != "/" }
    .map { it.replace("\"", "").replace("'", "") }
    .mapNotNull { rule(it, "(A.memberOfSheet('${it.trim()}'))") }

private fun condition(entry: Json.Object): String = entry.members("conditions").mapNotNull { (type, data) ->
    val first = (data as? Json.Object)?.text("primary").orEmpty().trim()
    val second = (data as? Json.Object)?.text("secondary").orEmpty().trim()
    // A project file numbers the conditions of one type.
    val text = when (type.substringBefore('-')) {
        "REFERENCE" -> first.split(',').joinToString(" || ") { "A.Reference == '${it.trim()}'" }
        "FOOTPRINT" -> if (first.isEmpty()) "" else "A.Library_Link == '$first'"
        "SIDE" -> if (first == "Any") "" else "A.Layer == '${if (first == "Front") "F.Cu" else "B.Cu"}'"
        "ROTATION" -> first.toIntOrNull()?.let { "A.Orientation == $it deg" }.orEmpty()
        "FOOTPRINT_FIELD" -> if (first.isEmpty() || second.isEmpty()) "" else "A.getField('$first') == '$second'"
        "CUSTOM" -> first
        "SHEET_NAME" -> if (first.isEmpty()) "" else "A.memberOfSheet('$first')"
        else -> ""
    }
    if (text.isEmpty()) null else "($text)"
}.joinToString(if (entry.text("conditions_operator") == "ALL") " && " else " || ")

package dittotrace.settings.format

import dittotrace.drawing.format.Entries
import dittotrace.files.Json
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.flag

private const val ASSIGNMENTS = "component_class_settings.assignments"
private const val OF_SHEETS = "component_class_settings.sheet_component_classes.enabled"
private const val BY_SHEET = "by sheet"
private const val CLASS = "component_class"
private const val OPERATOR = "conditions_operator"

private val CONDITIONS = mapOf(
    "REFERENCE" to "reference",
    "FOOTPRINT" to "footprint",
    "SIDE" to "side",
    "ROTATION" to "turned",
    "FOOTPRINT_FIELD" to "field",
    "CUSTOM" to "condition",
    "SHEET_NAME" to "sheet",
)

private class Condition(val key: String, val value: String, val second: String)

private class Assignment(val name: String, val needsAll: Boolean, val conditions: List<Condition>)

/** Writes which parts are in which class. */
internal fun YamlWriter.componentClasses(left: SettingsLeft) {
    val hasSheets = left.take(OF_SHEETS) { (it as? Json.Flag)?.value } ?: false
    val all = left.take(ASSIGNMENTS) { json ->
        objects(json)?.filter { !it.isNothing }?.map { assignment(it) ?: return@take null }
    }.orEmpty()
    section("component classes") {
        for (assignment in all) item { assignment(assignment) }
        if (hasSheets) item { flag(BY_SHEET, true) }
    }
}

private fun YamlWriter.assignment(assignment: Assignment) {
    text("class", assignment.name)
    if (assignment.needsAll) flag("needs all", true)
    list("parts", assignment.conditions) { condition ->
        item {
            text(condition.key, condition.value)
            if (condition.second.isNotEmpty()) text("is", condition.second)
        }
    }
}

private fun assignment(json: Json.Object): Assignment? {
    val conditions = json.members("conditions").map { (type, data) ->
        // A project file numbers the conditions of one type.
        val key = CONDITIONS[type.substringBefore('-')] ?: return null
        val said = data as? Json.Object ?: return null
        Condition(key, said.text("primary").orEmpty(), said.text("secondary").orEmpty())
    }
    return Assignment(json.text(CLASS) ?: return null, json.text(OPERATOR) == "ALL", conditions)
}

internal fun YamlNode.componentClasses(into: SettingsRead) {
    val all = ArrayList<Json>()
    for (entries in list { Entries(it) }) {
        if (entries.flag(BY_SHEET)) into[OF_SHEETS] = Json.Flag(true) else all += assignment(entries)
        entries.finish()
    }
    into[ASSIGNMENTS] = Json.Array(all)
}

private fun assignment(entries: Entries): Json {
    val name = entries.need("class").text()
    val operator = if (entries.flag("needs all")) "ALL" else "ANY"
    val conditions = LinkedHashMap<String, Json>()
    for (condition in entries.take("parts")?.list { condition(Entries(it), it) }.orEmpty()) {
        val type = CONDITIONS.entries.first { it.value == condition.key }.key
        val number = conditions.keys.count { it.substringBefore('-') == type }
        val data = linkedMapOf<String, Json>("primary" to Json.Text(condition.value))
        if (condition.second.isNotEmpty()) data["secondary"] = Json.Text(condition.second)
        conditions[if (number == 0) type else "$type-$number"] = Json.Object(data)
    }
    return Json.Object(mapOf(CLASS to Json.Text(name), OPERATOR to Json.Text(operator), "conditions" to Json.Object(conditions)))
}

private fun condition(entries: Entries, node: YamlNode): Condition {
    val key = CONDITIONS.values.find { it in entries } ?: node.fail("This can be one of ${CONDITIONS.values.joinToString()}")
    return Condition(key, entries.text(key), entries.text("is")).also { entries.finish() }
}

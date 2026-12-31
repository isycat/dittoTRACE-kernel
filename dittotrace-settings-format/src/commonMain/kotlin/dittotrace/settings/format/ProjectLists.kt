package dittotrace.settings.format

import dittotrace.drawing.Color
import dittotrace.files.Json
import dittotrace.model.NATURAL_ORDER
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.flag

internal const val BUSES = "schematic.bus_aliases"
internal const val USED = "schematic.used_designators"

/** Says that the names of buses are those that sheets have, as in projects of older versions. */
internal const val BUSES_IN_SHEETS = "bus names in sheets"

private fun texts(json: Json): List<String>? = when (json) {
    is Json.Text -> listOf(json.value).filter { it.isNotEmpty() }
    is Json.Array -> json.items.map { (it as? Json.Text ?: return null).value }
    else -> null
}

private fun Map<String, Json>.allTexts(): Map<String, List<String>>? = mapValues { texts(it.value) ?: return null }

private fun textList(texts: List<String>) = Json.Array(texts.map(Json::Text))

/** Writes lists of texts by name, each on one line. */
internal fun YamlWriter.listsByName(key: String, left: SettingsLeft, path: String) {
    val lists = left.take(path) { (it as? Json.Object)?.members?.allTexts() } ?: return
    section(key) { for (name in lists.keys.sortedWith(NATURAL_ORDER)) texts(name, lists.getValue(name)) }
}

internal fun YamlNode.listsByName(): Json = Json.Object(map { textList(it.texts()) })

/** Writes which nets are in which class. The order is kept, as the first class of a net that has a value for something decides it. */
internal fun YamlWriter.patterns(left: SettingsLeft, path: String) {
    val patterns = left.take(path) { json ->
        objects(json)?.map { entry -> (entry.text("pattern") ?: return@take null) to (entry.text("netclass") ?: return@take null) }
    } ?: return
    list("nets in classes", patterns) { (pattern, name) -> item { text(pattern, name) } }
}

internal fun YamlNode.patterns(): Json = Json.Array(
    list { node ->
        val (pattern, name) = node.map { it.text() }.entries.singleOrNull() ?: node.fail("Each item has one pattern and the class for it")
        Json.Object(mapOf("netclass" to Json.Text(name), "pattern" to Json.Text(pattern)))
    },
)

internal fun YamlWriter.colors(key: String, left: SettingsLeft, path: String) {
    val colors = left.take(path) { json ->
        (json as? Json.Object)?.members?.mapValues { (it.value as? Json.Text)?.value?.let(Color::parse) ?: return@take null }
            ?.takeIf { all -> all.values.all { Color.parse(it.toCss()) == it && Color.parse(it.toHex()) == it } }
    } ?: return
    section(key) { for (net in colors.keys.sortedWith(NATURAL_ORDER)) text(net, colors.getValue(net).digits()) }
}

private fun Color.digits() = toHex().lowercase().let { if (alpha == 1.0) it.dropLast(2) else it }

internal fun YamlNode.colors(): Json =
    Json.Object(map { node -> Json.Text((Color.parse(node.text()) ?: node.fail("A colour is written as '#c84db0'")).toCss()) })

internal fun YamlWriter.buses(left: SettingsLeft) {
    if (left[BUSES] !is Json.Object) {
        left.drop(BUSES)
        flag(BUSES_IN_SHEETS, true)
    } else {
        listsByName("bus names", left, BUSES)
    }
}

/** Writes the references that were given at some time, each run of them in a row of its own. */
internal fun YamlWriter.usedReferences(left: SettingsLeft) {
    val used = left.take(USED) { (it as? Json.Text)?.value } ?: return
    list("used references", used.split(',').map { it.trim() }.filter { it.isNotEmpty() }) { textItem(it) }
}

package dittotrace.settings.format

import dittotrace.drawing.format.LINE
import dittotrace.drawing.format.written
import dittotrace.files.Json
import dittotrace.model.NATURAL_ORDER
import dittotrace.nets.NetClass
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.write

internal const val KICAD = "kicad settings"

/** The objects of a list; null where [json] is something else. */
internal fun objects(json: Json?): List<Json.Object>? =
    (json as? Json.Array)?.items?.let { items -> items.filterIsInstance<Json.Object>().takeIf { it.size == items.size } }

/** Writes a list of things below [key] that one line of the [form] says each, where that says all. */
internal fun YamlWriter.lines(key: String, form: SettingLine, left: SettingsLeft, path: String) {
    val values = left.take(path) { json -> objects(json)?.let { all -> all.map { lineOf(it, form) ?: return@take null } } } ?: return
    list(key, values) { lineItem { write(it) } }
}

internal fun lineOf(json: Json.Object, form: SettingLine) = if (form.fits(json)) {
    val left = SettingsLeft(json)
    form.take(left).takeIf { left.settings.without(null).isNothing }
} else {
    null
}

internal fun YamlNode.lines(form: SettingLine): Json = Json.Array(list { form.read(it.line()).settings })

/** Writes the texts by name that are at [path]. */
internal fun YamlWriter.textsByName(key: String, left: SettingsLeft, path: String) {
    val texts = left.take(path) { json -> (json as? Json.Object)?.members?.takeIf { all -> all.values.all { it is Json.Text } } } ?: return
    section(key) { for (name in texts.keys.sortedWith(NATURAL_ORDER)) text(name, (texts.getValue(name) as Json.Text).value) }
}

internal fun YamlNode.textsByName(): Json = Json.Object(map { Json.Text(it.text()) })

/** The sizes of the class that nets are in by default. */
private val DEFAULT_CLASS = Json.parse(
    """{"clearance": 0.2, "track_width": 0.2, "via_diameter": 0.6, "via_drill": 0.3, "microvia_diameter": 0.3, "microvia_drill": 0.1,
    "diff_pair_width": 0.2, "diff_pair_gap": 0.25, "diff_pair_via_gap": 0.25, "wire_width": 6, "bus_width": 12, "line_style": 0,
    "priority": 2147483647}""",
) as Json.Object

private const val PRIORITY = "priority"

/** The class that nets are in by default, with a [priority] where it has none. */
internal fun Json.Object.withDefaultPriority(priority: Json = DEFAULT_CLASS.getValue(PRIORITY)): Json.Object =
    if (text("name") == NetClass.DEFAULT_NAME && this[PRIORITY] == null) with(PRIORITY, priority) else this

private fun Json.Object.getValue(name: String): Json = members.getValue(name)

/** Writes the part of the net classes that [table] has, each class with a line. */
internal class ClassLines(private val table: SettingTable) {
    private val form = SettingLine(table)
    private val texts = table.all.filter { it.kind == null }
    private val hasPriority = table.find(PRIORITY) != null

    /** Classes with a name that is there once. */
    private fun classes(json: Json?): Map<String, Json.Object>? {
        val all = objects(json) ?: return null
        val byName = all.associateBy { it.text("name") ?: return null }
        @Suppress("UNCHECKED_CAST") // A class without a name has ended this already.
        return byName.takeIf { it.size == all.size } as Map<String, Json.Object>?
    }

    fun write(yaml: YamlWriter, left: SettingsLeft) {
        val classes = left.take(CLASSES, ::classes) ?: return
        val order = compareBy<String> { it != NetClass.DEFAULT_NAME }.then(NATURAL_ORDER)
        yaml.section("net classes") { for (name in classes.keys.sortedWith(order)) netClass(name, classes.getValue(name)) }
    }

    private fun YamlWriter.netClass(name: String, json: Json.Object) {
        // KiCad takes a default class without a priority for one of the lowest, which it writes otherwise.
        val whole = if (hasPriority) json.withDefaultPriority(Json.of(-1)) else json
        val left = SettingsLeft(whole.without("name").without(null))
        val said = form.take(left, if (name == NetClass.DEFAULT_NAME) DEFAULT_CLASS else null)
        val saidTexts = texts.mapNotNull { setting ->
            (left[setting.path] as? Json.Text)?.let { setting.word to it.value }.also { left.drop(setting.path) }
        }.filter { it.second.isNotEmpty() }
        if (saidTexts.isEmpty() && left.settings.isNothing) return written(name, said)
        section(name) {
            written(LINE, said)
            for ((word, text) in saidTexts) text(word, text)
            plain(KICAD, left.settings)
        }
    }

    fun read(node: YamlNode): Json = Json.Array(node.map { netClass(it) }.map { (name, json) -> named(json, name) })

    private fun named(json: Json.Object, name: String): Json.Object =
        json.with("name", Json.Text(name)).let { if (hasPriority) it.withDefaultPriority() else it }

    private fun netClass(node: YamlNode): Json.Object {
        if (!node.hasEntries) return form.read(node.line()).settings
        val read = SettingsRead()
        node.entries { key, entry ->
            when (key) {
                LINE -> form.read(entry.line()).settings.members.forEach { (path, value) -> read[path] = value }
                KICAD -> (entry.plain() as? Json.Object)?.members?.forEach { (path, value) -> read[path] = value }
                else -> read[(texts.find { it.word == key } ?: entry.unknown(key)).path] = Json.Text(entry.text())
            }
        }
        return read.settings
    }
}

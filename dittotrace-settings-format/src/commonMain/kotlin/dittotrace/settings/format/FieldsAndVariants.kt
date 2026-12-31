package dittotrace.settings.format

import dittotrace.drawing.format.Entries
import dittotrace.files.Json
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.flag

internal const val FIELD_NAMES = "schematic.drawing.field_names"
internal const val VARIANTS = "schematic.variants"

/** Writes the names of fields that every symbol can have, and what of them is a link or shown. */
internal fun YamlWriter.fieldNames(left: SettingsLeft) {
    val fields = left.take(FIELD_NAMES) { json -> objects(json)?.takeIf { all -> all.all { it.text("name") != null } } } ?: return
    list("field names", fields) { field ->
        item {
            text("field", field.text("name").orEmpty())
            if (field.flag("url") == true) flag("link", true)
            if (field.flag("visible") == true) flag("shown", true)
        }
    }
}

internal fun YamlNode.fieldNames(): Json = Json.Array(
    list { node ->
        val entries = Entries(node)
        val field = mapOf(
            "name" to Json.Text(entries.need("field").text()),
            "url" to Json.Flag(entries.flag("link")),
            "visible" to Json.Flag(entries.flag("shown")),
        )
        entries.finish()
        Json.Object(field)
    },
)

/** Writes the variants of the design and what they are for, in their order. */
internal fun YamlWriter.variants(left: SettingsLeft) {
    val variants = left.take(VARIANTS) { json ->
        val all = objects(json)
        all?.associate { (it.text("name") ?: return@take null) to it.text("description").orEmpty() }?.takeIf { it.size == all.size }
    } ?: return
    section("variants") { for ((name, about) in variants) text(name, about) }
}

internal fun YamlNode.variants(): Json = Json.Array(
    map { it.text() }.map { (name, about) -> Json.Object(mapOf("name" to Json.Text(name), "description" to Json.Text(about))) },
)

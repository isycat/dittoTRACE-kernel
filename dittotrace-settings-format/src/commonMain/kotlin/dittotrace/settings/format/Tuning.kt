package dittotrace.settings.format

import dittotrace.drawing.format.Entries
import dittotrace.drawing.format.LINE
import dittotrace.drawing.format.written
import dittotrace.files.Json
import dittotrace.yaml.LineValues
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.write

internal const val TUNING = "tuning"

private const val NAME = "profile_name"
private const val LAYERS = "layer_entries"
private const val VIAS = "via_overrides"

private class Profile(val name: String, val line: LineValues, val layers: List<LineValues>, val vias: List<LineValues>)

/** Writes the profiles that nets are tuned to. Where a file says more of one than there are words for, all stay with what is left. */
internal fun YamlWriter.tuning(left: SettingsLeft) {
    val profiles = left.take(PROFILES) { json -> objects(json)?.let { all -> all.map { profile(it) ?: return@take null } } } ?: return
    list(TUNING, profiles) { profile ->
        item {
            text("profile", profile.name)
            written(LINE, profile.line)
            list("layers", profile.layers) { lineItem { write(it) } }
            list("vias", profile.vias) { lineItem { write(it) } }
        }
    }
}

private fun profile(json: Json.Object): Profile? {
    val left = SettingsLeft(json)
    val name = left.take(NAME) { (it as? Json.Text)?.value } ?: return null
    val line = PROFILE.take(left)
    val layers = left.take(LAYERS) { all(it, PROFILE_LAYER) }.orEmpty()
    val vias = left.take(VIAS) { all(it, PROFILE_VIA) }.orEmpty()
    return if (left.settings.without(null).isNothing) Profile(name, line, layers, vias) else null
}

private fun all(json: Json, form: SettingLine): List<LineValues>? = objects(json)?.map { lineOf(it, form) ?: return null }

internal fun YamlNode.tuning(): Json = Json.Array(
    list { node ->
        val entries = Entries(node)
        val name = entries.need("profile").text()
        val line = entries.take(LINE)?.let { PROFILE.read(it.line()).settings } ?: PROFILE.usual()
        val layers = entries.take("layers")?.lines(PROFILE_LAYER) ?: Json.Array(emptyList())
        val vias = entries.take("vias")?.lines(PROFILE_VIA) ?: Json.Array(emptyList())
        entries.finish()
        line.with(NAME, Json.Text(name)).with(LAYERS, layers).with(VIAS, vias)
    },
)

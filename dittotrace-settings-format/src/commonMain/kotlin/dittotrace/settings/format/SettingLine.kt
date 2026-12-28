package dittotrace.settings.format

import dittotrace.files.Json
import dittotrace.yaml.LineForm
import dittotrace.yaml.LineReader
import dittotrace.yaml.LineSlot
import dittotrace.yaml.LineValues
import dittotrace.yaml.ValueKind
import dittotrace.yaml.read

/** The form of a line that says several settings of one thing, each with its word. Those that are texts are not in it. */
class SettingLine(table: SettingTable, firsts: SettingTable = SettingTable()) : LineForm() {
    private class Link<T : Any>(val setting: Setting<T>, val slot: LineSlot<T>) {
        fun take(from: SettingsLeft, into: LineValues, isUsual: (Setting<T>, T) -> Boolean) {
            val value = from.take(setting.path, setting::value) ?: return
            if (!isUsual(setting, value)) into[slot] = value
        }

        fun read(from: LineValues, into: SettingsRead) {
            into[setting.path] = setting.json(from[slot] ?: setting.usual ?: return)
        }
    }

    private val firstLinks = firsts.all.mapNotNull { link(it) { kind -> first(it.word, kind) } }
    private val links = table.all.mapNotNull { link(it) { kind -> word(it.word, kind) } }

    private fun <T : Any> link(setting: Setting<T>, slot: (ValueKind<T>) -> LineSlot<T>): Link<T>? =
        setting.kind?.let { Link(setting, slot(it)) }

    /** Takes what the line can say from [json]. For what is not said there, or as in [usual], it says nothing. */
    internal fun take(json: SettingsLeft, usual: Json.Object? = null): LineValues {
        val values = LineValues(this)
        for (link in firstLinks) link.take(json, values) { _, _ -> false }
        for (link in links) {
            link.take(json, values) { setting, value -> value == setting.usual || usual?.get(setting.path)?.let(setting::value) == value }
        }
        return values
    }

    /** Whether [json] has all that such a line has to say. */
    internal fun fits(json: Json.Object): Boolean = firstLinks.all { link -> json[link.setting.path]?.let(link.setting::value) != null }

    /** What a line without a word says. */
    internal fun usual(): Json.Object = SettingsRead().also { read -> links.forEach { it.read(LineValues(this), read) } }.settings

    /** What the line says, with the usual value of each setting that has one and is not in the line. */
    internal fun read(line: LineReader): SettingsRead {
        val values = line.read(LineValues(this))
        line.finish()
        return SettingsRead().also { read -> (firstLinks + links).forEach { it.read(values, read) } }
    }
}
